package org.egov.eligibility;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.egov.eligibility.engine.EligibilityEngine;
import org.egov.eligibility.facts.RecordLookup;
import org.egov.eligibility.facts.RecordLookup.Answer;
import org.egov.eligibility.facts.RecordLookup.Caller;
import org.egov.eligibility.model.Model.AppliesTo;
import org.egov.eligibility.model.Model.CheckResult;
import org.egov.eligibility.model.Model.Mode;
import org.egov.eligibility.model.Model.Outcome;
import org.egov.eligibility.model.Model.RecordCheck;
import org.egov.eligibility.model.Model.Rule;
import org.egov.eligibility.model.Model.RuleKind;
import org.egov.eligibility.model.Model.RuleOutcome;
import org.egov.eligibility.model.Model.RuleSet;
import org.egov.eligibility.model.Model.Text;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The total time budget for register and licence look-ups in one check: a slow register can never make the block
 * answer late, and what could not be asked in time becomes "an officer checks", never a yes or no.
 */
class LookupBudgetTest {

	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T06:00:00Z"), ZoneOffset.UTC);

	private static Text t(String en) {
		return new Text(null, Map.of("en", en));
	}

	private static Rule recordRule(String id) {
		return new Rule(id, RuleKind.RECORD, t("Registered " + id), t("s"), null, null,
				new RecordCheck("schema-" + id, Map.of("number", "$.number"), "$today", RecordCheck.Require.EXISTS),
				t("Not registered"), t("Register first"), null);
	}

	private static final RuleSet FOUR_LOOKUPS = new RuleSet("B", 1, null, null, new AppliesTo("STUDIO", "S"),
			List.of(recordRule("A"), recordRule("B"), recordRule("C"), recordRule("D")), null);

	private static final Map<String, Object> ANSWERS = Map.of("number", "X-1");

	/** A register that takes the given time to answer FOUND, counting the calls it gets. */
	private static RecordLookup slow(Duration each, AtomicInteger calls) {
		return (Caller c, String s, Map<String, Object> m, LocalDate d) -> {
			calls.incrementAndGet();
			try {
				Thread.sleep(each.toMillis());
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return Answer.UNAVAILABLE;
			}
			return Answer.FOUND;
		};
	}

	@Test
	void aSlowRegisterCannotMakeTheCheckLateAndUnaskedRulesGoToTheOfficer() {
		AtomicInteger calls = new AtomicInteger();
		EligibilityEngine engine = new EligibilityEngine(slow(Duration.ofMillis(1500), calls), CLOCK,
				Duration.ofMillis(400));
		long start = System.nanoTime();
		CheckResult r = engine.check(FOUR_LOOKUPS, ANSWERS, Mode.SUBMIT, "en", new Caller("T", null, null));
		long tookMs = (System.nanoTime() - start) / 1_000_000;

		// Four look-ups of 1.5 s each would take 6 s; the budget stops it at about 0.4 s.
		assertThat(tookMs).isLessThan(1200);
		assertThat(r.outcome()).isEqualTo(Outcome.NEEDS_CHECK);
		assertThat(r.results()).allSatisfy(x -> assertThat(x.outcome()).isEqualTo(RuleOutcome.NEEDS_CHECK));
		// Once the time is used up, the remaining look-ups are not even made.
		assertThat(calls.get()).isEqualTo(1);
	}

	@Test
	void fastLookUpsWithinTheBudgetAnswerAsUsual() {
		AtomicInteger calls = new AtomicInteger();
		EligibilityEngine engine = new EligibilityEngine(slow(Duration.ofMillis(20), calls), CLOCK,
				Duration.ofMillis(2000));
		CheckResult r = engine.check(FOUR_LOOKUPS, ANSWERS, Mode.SUBMIT, "en", new Caller("T", null, null));
		assertThat(r.outcome()).isEqualTo(Outcome.ELIGIBLE);
		assertThat(calls.get()).isEqualTo(4);
	}

	@Test
	void withoutABudgetNothingChanges() {
		AtomicInteger calls = new AtomicInteger();
		EligibilityEngine engine = new EligibilityEngine(slow(Duration.ofMillis(5), calls), CLOCK);
		CheckResult r = engine.check(FOUR_LOOKUPS, ANSWERS, Mode.SUBMIT, "en", new Caller("T", null, null));
		assertThat(r.outcome()).isEqualTo(Outcome.ELIGIBLE);
		assertThat(calls.get()).isEqualTo(4);
	}
}
