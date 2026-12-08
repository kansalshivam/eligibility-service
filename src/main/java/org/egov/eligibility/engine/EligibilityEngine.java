package org.egov.eligibility.engine;

import org.egov.eligibility.engine.ConditionEvaluator.Evaluation;
import org.egov.eligibility.engine.ConditionEvaluator.Tri;
import org.egov.eligibility.client.RecordLookup;
import org.egov.eligibility.client.RecordLookup.Answer;
import org.egov.eligibility.client.RecordLookup.Caller;
import org.egov.eligibility.dto.Model.CheckResult;
import org.egov.eligibility.dto.Model.FactUsed;
import org.egov.eligibility.dto.Model.Mode;
import org.egov.eligibility.dto.Model.OnFail;
import org.egov.eligibility.dto.Model.Outcome;
import org.egov.eligibility.dto.Model.RecordCheck;
import org.egov.eligibility.dto.Model.Question;
import org.egov.eligibility.dto.Model.Rule;
import org.egov.eligibility.dto.Model.RuleKind;
import org.egov.eligibility.dto.Model.RuleOutcome;
import org.egov.eligibility.dto.Model.RuleResult;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.dto.Model.RuleSetRef;
import org.egov.eligibility.dto.Model.Text;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Checks one application against one rule set.
 *
 * <p>Per rule: {@code PASS}, {@code FAIL}, {@code NEEDS_CHECK} or {@code NOT_APPLICABLE} (its {@code when} condition
 * is false). Overall: {@code NOT_ELIGIBLE} if any rule failed with {@code onFail: NOT_ELIGIBLE}; otherwise
 * {@code NEEDS_CHECK} if any rule needs a person (or failed with {@code onFail: NEEDS_CHECK}); otherwise
 * {@code ELIGIBLE}. A missing answer, a wrong type or an unreachable registry always becomes {@code NEEDS_CHECK},
 * never a silent pass or fail.
 */
public class EligibilityEngine {

	private final RecordLookup records;

	private final Clock clock;

	/** Longest time all register and licence look-ups of one check may take together; null = no limit. */
	private final Duration lookupBudget;

	public EligibilityEngine(RecordLookup records, Clock clock) {
		this(records, clock, null);
	}

	/**
	 * @param lookupBudget total time all register and licence look-ups of one check may take together. A technical
	 * value, not a policy: it keeps the block's answer well inside the host's own time limit for the call. When it runs
	 * out, the look-ups not yet answered say "an officer checks", never a yes or no.
	 */
	public EligibilityEngine(RecordLookup records, Clock clock, Duration lookupBudget) {
		this.records = records;
		this.clock = clock;
		this.lookupBudget = lookupBudget == null || lookupBudget.isZero() || lookupBudget.isNegative() ? null
				: lookupBudget;
	}

	public CheckResult check(RuleSet ruleSet, Map<String, Object> answers, Mode mode, String locale, Caller caller) {
		Map<String, Object> safeAnswers = answers == null ? Map.of() : answers;
		LocalDate today = LocalDate.now(clock);
		ConditionEvaluator evaluator = new ConditionEvaluator(today);
		List<RuleResult> results = new ArrayList<>();
		long deadline = lookupBudget == null ? Long.MAX_VALUE : System.nanoTime() + lookupBudget.toNanos();
		for (Rule rule : ruleSet.rules()) {
			results.add(checkRule(rule, safeAnswers, evaluator, today, locale, caller, questions(ruleSet), deadline));
		}
		Outcome outcome = overall(ruleSet.rules(), results);
		boolean guidanceOnly = mode == Mode.PRECHECK;
		return new CheckResult(outcome, mode, guidanceOnly, new RuleSetRef(ruleSet.code(), ruleSet.versionOrOne()),
				Instant.now(clock), summary(outcome, results, guidanceOnly, locale), results);
	}

	private RuleResult checkRule(Rule rule, Map<String, Object> answers, ConditionEvaluator evaluator,
			LocalDate today, String locale, Caller caller, Map<String, Question> questions, long deadline) {
		List<FactUsed> facts = new ArrayList<>();

		// 1. Does the rule apply to this application at all?
		if (rule.when() != null) {
			Evaluation when = evaluator.evaluate(rule.when(), answers);
			addAnswerFacts(facts, when);
			if (when.value() == Tri.FALSE) {
				return result(rule, RuleOutcome.NOT_APPLICABLE, null, locale, facts);
			}
			if (when.value() == Tri.UNKNOWN) {
				return missing(rule, when.fieldsMissing(), questions, locale, facts);
			}
		}

		// 2. Check it.
		return switch (rule.kind()) {
			case PERSON -> result(rule, RuleOutcome.NEEDS_CHECK, null, locale, facts);
			case ANSWER -> {
				Evaluation check = evaluator.evaluate(rule.check(), answers);
				addAnswerFacts(facts, check);
				yield switch (check.value()) {
					case TRUE -> result(rule, RuleOutcome.PASS, null, locale, facts);
					case FALSE -> result(rule, failOutcome(rule), text(rule.failReason(), locale), locale, facts);
					case UNKNOWN -> missing(rule, check.fieldsMissing(), questions, locale, facts);
				};
			}
			case RECORD -> checkRecord(rule, answers, today, locale, caller, facts, questions, deadline);
		};
	}

	private RuleResult checkRecord(Rule rule, Map<String, Object> answers, LocalDate today, String locale,
			Caller caller, List<FactUsed> facts, Map<String, Question> questions, long deadline) {
		RecordCheck rc = rule.record();
		Map<String, Object> match = new LinkedHashMap<>();
		List<String> missing = new ArrayList<>();
		for (Map.Entry<String, String> e : rc.match().entrySet()) {
			String field = ConditionEvaluator.stripRef(e.getValue());
			Object v = AnswerPath.get(answers, field);
			boolean present = !ConditionEvaluator.isEmpty(v);
			facts.add(new FactUsed(field, "answer", present));
			if (present) {
				match.put(e.getKey(), v);
			}
			else {
				missing.add(field);
			}
		}
		LocalDate activeOn = null;
		if (rc.activeOn() != null) {
			if ("$today".equals(rc.activeOn())) {
				activeOn = today;
			}
			else {
				String field = ConditionEvaluator.stripRef(rc.activeOn());
				Object v = AnswerPath.get(answers, field);
				activeOn = ConditionEvaluator.asDate(v);
				facts.add(new FactUsed(field, "answer", activeOn != null));
				if (activeOn == null) {
					missing.add(field);
				}
			}
		}
		if (!missing.isEmpty()) {
			return missing(rule, Set.copyOf(missing), questions, locale, facts);
		}
		Answer answer = findWithin(deadline, caller, rc.schema(), match, activeOn);
		facts.add(new FactUsed(rc.schema(), "registry", answer != Answer.UNAVAILABLE));
		if (answer == Answer.UNAVAILABLE) {
			return new RuleResult(rule.id(), rule.kind(), RuleOutcome.NEEDS_CHECK,
					text(rule.label(), locale), Messages.get("ELIG_RECORD_UNAVAILABLE", locale), null,
					text(rule.source(), locale), List.copyOf(facts));
		}
		boolean wantFound = rc.requireOrDefault() == RecordCheck.Require.EXISTS;
		boolean passed = (answer == Answer.FOUND) == wantFound;
		return passed ? result(rule, RuleOutcome.PASS, null, locale, facts)
				: result(rule, failOutcome(rule), text(rule.failReason(), locale), locale, facts);
	}

	/**
	 * Asks the register, but never past the check's deadline: with no time left the look-up is not made, and a look-up
	 * still running when the time runs out is abandoned. Either way the answer is UNAVAILABLE, which the rule reports as
	 * "an officer checks".
	 */
	private Answer findWithin(long deadline, Caller caller, String schema, Map<String, Object> match, LocalDate activeOn) {
		if (deadline == Long.MAX_VALUE) {
			return records.find(caller, schema, match, activeOn);
		}
		long left = deadline - System.nanoTime();
		if (left <= 0) {
			return Answer.UNAVAILABLE;
		}
		FutureTask<Answer> task = new FutureTask<>(
				() -> records.find(caller, schema, match, activeOn));
		Thread.ofVirtual().name("eligibility-lookup").start(task);
		try {
			return task.get(left, TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException e) {
			task.cancel(true);
			return Answer.UNAVAILABLE;
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			task.cancel(true);
			return Answer.UNAVAILABLE;
		}
		catch (ExecutionException e) {
			return Answer.UNAVAILABLE;
		}
	}

	private static RuleOutcome failOutcome(Rule rule) {
		return rule.onFailOrDefault() == OnFail.NEEDS_CHECK ? RuleOutcome.NEEDS_CHECK : RuleOutcome.FAIL;
	}

	private static void addAnswerFacts(List<FactUsed> facts, Evaluation evaluation) {
		for (String field : evaluation.fieldsRead()) {
			facts.add(new FactUsed(field, "answer", !evaluation.fieldsMissing().contains(field)));
		}
	}

	private static Map<String, Question> questions(RuleSet ruleSet) {
		return ruleSet.questions() == null ? Map.of() : ruleSet.questions();
	}

	/**
	 * A rule that cannot be decided because an answer is missing or unreadable. The reason names the form's own
	 * question where the rule set has it (an item field reads as its list's question), and the next step says to
	 * answer it: the rule's own next step is for when the condition is not met, which is not known here.
	 */
	private static RuleResult missing(Rule rule, Set<String> fields, Map<String, Question> questions, String locale,
			List<FactUsed> facts) {
		String reason;
		String next;
		if (fields.isEmpty()) {
			reason = Messages.get("ELIG_UNEXPECTED_VALUE", locale);
			next = Messages.get("ELIG_NEXT_OFFICER", locale);
		}
		else {
			reason = Messages.get("ELIG_NOT_ENOUGH_INFO", locale, fields.stream()
				.map(f -> asked(f, questions, locale))
				.distinct()
				.sorted()
				.collect(java.util.stream.Collectors.joining("; ")));
			next = Messages.get("ELIG_NEXT_ANSWER", locale);
		}
		return new RuleResult(rule.id(), rule.kind(), RuleOutcome.NEEDS_CHECK, text(rule.label(), locale), reason,
				next, text(rule.source(), locale), List.copyOf(facts));
	}

	private static String asked(String field, Map<String, Question> questions, String locale) {
		Question q = questions.get(field);
		if (q == null && field.contains(".")) {
			q = questions.get(field.substring(0, field.indexOf('.')));
		}
		return q != null && q.label() != null ? q.label().in(locale) : field;
	}

	private static RuleResult result(Rule rule, RuleOutcome outcome, String reason, String locale,
			List<FactUsed> facts) {
		// Here NEEDS_CHECK on a non-person rule means the condition was not met and the rule sends it to an officer.
		String next = outcome == RuleOutcome.FAIL || (outcome == RuleOutcome.NEEDS_CHECK && rule.kind() != RuleKind.PERSON)
				? text(rule.nextStep(), locale) : null;
		if (outcome == RuleOutcome.NEEDS_CHECK && rule.kind() == RuleKind.PERSON && reason == null) {
			reason = Messages.get("ELIG_OFFICER_CHECKS", locale);
		}
		return new RuleResult(rule.id(), rule.kind(), outcome, text(rule.label(), locale), reason, next,
				text(rule.source(), locale), List.copyOf(facts));
	}

	private static String text(Text t, String locale) {
		return t == null ? null : t.in(locale);
	}

	private static Outcome overall(List<Rule> rules, List<RuleResult> results) {
		boolean needsCheck = false;
		for (RuleResult r : results) {
			if (r.outcome() == RuleOutcome.FAIL) {
				return Outcome.NOT_ELIGIBLE;
			}
			if (r.outcome() == RuleOutcome.NEEDS_CHECK) {
				needsCheck = true;
			}
		}
		return needsCheck ? Outcome.NEEDS_CHECK : Outcome.ELIGIBLE;
	}

	private static String summary(Outcome outcome, List<RuleResult> results, boolean guidanceOnly, String locale) {
		long failed = results.stream().filter(r -> r.outcome() == RuleOutcome.FAIL).count();
		long toCheck = results.stream().filter(r -> r.outcome() == RuleOutcome.NEEDS_CHECK).count();
		String text = switch (outcome) {
			case ELIGIBLE -> Messages.get("ELIG_SUM_ELIGIBLE", locale);
			case NOT_ELIGIBLE -> Messages.get("ELIG_SUM_NOT_ELIGIBLE", locale, failed);
			case NEEDS_CHECK -> Messages.get("ELIG_SUM_NEEDS_CHECK", locale, toCheck);
		};
		return guidanceOnly ? text + " " + Messages.get("ELIG_GUIDANCE_ONLY", locale) : text;
	}
}
