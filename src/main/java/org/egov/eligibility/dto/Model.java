package org.egov.eligibility.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The data shapes of the eligibility block, kept together so the whole contract reads in one place.
 *
 * <p>A {@link RuleSet} belongs to one service (an LnP licence type or a Studio service) in one account. Each
 * {@link Rule} is one of three kinds: {@code ANSWER} (a condition on the applicant's answers), {@code RECORD}
 * (a yes/no question to a registry that owns the fact) or {@code PERSON} (cannot be checked by a system; always goes
 * to an officer). No value in a rule is a default of this service: every number, date and list comes from the law or
 * the account that writes the rule set.
 */
public final class Model {

	private Model() {
	}

	/** Overall answer for one application. */
	public enum Outcome {
		ELIGIBLE, NOT_ELIGIBLE, NEEDS_CHECK
	}

	/** Answer for one rule. */
	public enum RuleOutcome {
		PASS, FAIL, NEEDS_CHECK, NOT_APPLICABLE
	}

	public enum RuleKind {
		ANSWER, RECORD, PERSON
	}

	/**
	 * When the check runs. {@code PRECHECK}: a citizen checks before applying; the result is guidance only and is
	 * not a decision. {@code SUBMIT}: the check at submit, which the caller stores with the application.
	 */
	public enum Mode {
		PRECHECK, SUBMIT
	}

	/** What a failed rule does to the overall answer. */
	public enum OnFail {
		NOT_ELIGIBLE, NEEDS_CHECK
	}

	/**
	 * Localisable text: a localisation key plus fallback text per locale (for example {@code en}, {@code pt}).
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Text(String key, Map<String, String> text) {
		public String in(String locale) {
			if (text == null || text.isEmpty()) {
				return key;
			}
			if (locale != null) {
				String exact = text.get(locale);
				if (exact != null) {
					return exact;
				}
				String lang = locale.contains("_") ? locale.substring(0, locale.indexOf('_')) : locale;
				String byLang = text.get(lang);
				if (byLang != null) {
					return byLang;
				}
			}
			String en = text.get("en");
			return en != null ? en : text.values().iterator().next();
		}
	}

	/**
	 * A condition tree. A leaf has {@code field}, {@code op} and (for most operators) {@code value}. A group has
	 * exactly one of {@code all}, {@code any}, {@code not}, {@code anyItem} or {@code everyItem}. A {@code value} that
	 * is a string starting with {@code $.} refers to another answer; {@code $today} is the date of the check.
	 *
	 * <p>A leaf may compute its value first with {@code fn}: {@code ageYears} (whole years from the date in
	 * {@code field} to {@code asOf}, default today), {@code daysSince} / {@code daysUntil} (days between the date and
	 * {@code asOf}), {@code count} (items in the list {@code field}, or only those matching {@code where}),
	 * {@code sum} (the number {@code of} each item of the list {@code field}).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Condition(String field, String op, Object value, String fn, String of, String asOf,
			Condition where, List<Condition> all, List<Condition> any, Condition not, ItemCondition anyItem,
			ItemCondition everyItem) {

		/** A plain leaf or group, without a function or list condition. */
		public Condition(String field, String op, Object value, List<Condition> all, List<Condition> any,
				Condition not) {
			this(field, op, value, null, null, null, null, all, any, not, null, null);
		}

		public boolean isLeaf() {
			return all == null && any == null && not == null && anyItem == null && everyItem == null;
		}
	}

	/**
	 * A condition on the items of a list answer (household members, animals, products): {@code list} is the list's
	 * path; inside {@code where}, fields are the item's own fields.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ItemCondition(String list, Condition where) {
	}

	/**
	 * A yes/no question to a registry: is there a record in {@code schema} whose fields match the given answers
	 * ({@code match}: registry field to {@code $.answerField}), active on {@code activeOn} (an answer reference or
	 * {@code $today})? {@code require} says whether the rule passes when such a record EXISTS or when it does
	 * NOT_EXIST (for example "the origin district is not on the restricted list").
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RecordCheck(String schema, Map<String, String> match, String activeOn, Require require) {
		public enum Require {
			EXISTS, NOT_EXISTS
		}

		public Require requireOrDefault() {
			return require == null ? Require.EXISTS : require;
		}
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Rule(String id, RuleKind kind, Text label, Text source, Condition when, Condition check,
			RecordCheck record, Text failReason, Text nextStep, OnFail onFail) {
		public OnFail onFailOrDefault() {
			return onFail == null ? OnFail.NOT_ELIGIBLE : onFail;
		}
	}

	/** Which service a rule set belongs to. {@code product} is {@code LNP} or {@code STUDIO}. */
	public record AppliesTo(String product, String serviceCode) {
	}

	/** One answer option of a question: the stored value and how it reads. */
	public record Option(String value, Text label) {
	}

	/**
	 * How to ask for one answer a rule needs, taken from the service's own form (question text and options), so a
	 * check-before-applying screen can ask exactly what the form asks. Optional; never used to decide anything.
	 * {@code personal: true} marks an answer about the person (for example a date of birth), so a caller that strips
	 * personal data (Studio does, before every plug-in call) knows which fields it must decide to pass in.
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Question(Text label, String type, List<Option> options, Boolean personal) {

		public Question(Text label, String type, List<Option> options) {
			this(label, type, options, null);
		}
	}

	/**
	 * A field the rules read that needs approval (an identity number, a street-level address or location, a health
	 * fact), with the reason the rules need it. A rule set that reads such a field without listing it here is refused.
	 */
	public record SensitiveField(String field, String reason) {
	}

	/**
	 * Who published this version and when, saved with it by the block when it is published from the rule screen.
	 * {@code by}: the publisher's user id from the login (never a name, phone or email); {@code role}: the role that
	 * allowed it; {@code sensitiveApprovedBy}: the user id that approved the sensitive fields, when there are any.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Published(String by, String role, Instant at, String sensitiveApprovedBy, String blockVersion) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RuleSet(String code, Integer version, String tenantId, Text name, AppliesTo appliesTo,
			List<Rule> rules, Map<String, Question> questions, List<SensitiveField> sensitiveFields,
			Published published) {

		public RuleSet(String code, Integer version, String tenantId, Text name, AppliesTo appliesTo, List<Rule> rules,
				Map<String, Question> questions) {
			this(code, version, tenantId, name, appliesTo, rules, questions, null, null);
		}

		public int versionOrOne() {
			return version == null ? 1 : version;
		}

		/** The same rules as a new version for an account, with who published it. */
		public RuleSet asPublished(int newVersion, String tenant, Published by) {
			return new RuleSet(code, newVersion, tenant, name, appliesTo, rules, questions, sensitiveFields, by);
		}
	}

	// ---------- check request and result ----------

	/**
	 * A check request. Give either {@code ruleSetCode} or {@code serviceCode} (the LnP licence type code or the
	 * Studio service code the rule set applies to). {@code answers} are the applicant's form answers, as the caller
	 * already holds them; nothing else about the person is needed.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record CheckRequest(String ruleSetCode, Integer ruleSetVersion, String serviceCode, Mode mode,
			Map<String, Object> answers, String locale) {
		public Mode modeOrDefault() {
			return mode == null ? Mode.SUBMIT : mode;
		}
	}

	/** A fact a rule used, and where it came from. Values are not echoed back. */
	public record FactUsed(String name, String from, boolean present) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RuleResult(String ruleId, RuleKind kind, RuleOutcome outcome, String label, String reason,
			String nextStep, String source, List<FactUsed> factsUsed) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record RuleSetRef(String code, int version) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record CheckResult(Outcome outcome, Mode mode, boolean guidanceOnly, RuleSetRef ruleSet,
			Instant checkedAt, String summary, List<RuleResult> results) {
	}

	/** One problem found when validating a rule set. {@code ERROR} blocks publishing; {@code WARNING} does not. */
	public record Finding(String severity, String ruleId, String message) {
	}
}
