package org.egov.eligibility.engine;

import org.egov.eligibility.dto.Model.Condition;
import org.egov.eligibility.dto.Model.Finding;
import org.egov.eligibility.dto.Model.Rule;
import org.egov.eligibility.dto.Model.RuleKind;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.dto.Model.Text;
import org.egov.eligibility.exception.ApiException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks a rule set before it is published, so mistakes are caught by the person writing rules, not by an applicant.
 *
 * <p>{@code ERROR}: the rule set cannot be used (unknown operator, a rule without what its kind needs, duplicate
 * ids). {@code WARNING}: it works but should be looked at (no reason text, deep nesting, a field the form doesn't
 * have). Rules are kept deliberately shallow: deeper logic belongs in separate rules, so every result has a cause
 * a citizen can understand.
 */
public final class RuleSetValidator {

	/** Nesting beyond this is a warning: split into separate rules instead. */
	static final int MAX_DEPTH = 3;

	private RuleSetValidator() {
	}

	/**
	 * @param formFields field paths the service's form has (dotted), or {@code null} to skip that check
	 */
	public static List<Finding> validate(RuleSet rs, Set<String> formFields) {
		List<Finding> out = new ArrayList<>();
		if (rs == null) {
			out.add(error(null, "No rule set given."));
			return out;
		}
		if (blank(rs.code())) {
			out.add(error(null, "The rule set has no code."));
		}
		if (rs.appliesTo() == null || blank(rs.appliesTo().serviceCode())) {
			out.add(error(null, "The rule set does not say which service it applies to (appliesTo.serviceCode)."));
		}
		if (rs.rules() == null || rs.rules().isEmpty()) {
			out.add(error(null, "The rule set has no rules."));
			return out;
		}
		Set<String> ids = new HashSet<>();
		for (Rule r : rs.rules()) {
			if (r == null) {
				out.add(error(null, "A rule is empty."));
				continue;
			}
			String id = r.id();
			if (blank(id)) {
				out.add(error(null, "A rule has no id."));
				continue;
			}
			if (!ids.add(id)) {
				out.add(error(id, "Duplicate rule id."));
			}
			if (r.kind() == null) {
				out.add(error(id, "The rule has no kind (ANSWER, RECORD or PERSON)."));
				continue;
			}
			if (missingText(r.label())) {
				out.add(error(id, "The rule has no label: applicants and officers would not know what it means."));
			}
			if (r.when() != null) {
				checkCondition(id, "when", r.when(), 1, formFields, out);
			}
			switch (r.kind()) {
				case ANSWER -> {
					if (r.check() == null) {
						out.add(error(id, "An ANSWER rule needs a check."));
					}
					else {
						checkCondition(id, "check", r.check(), 1, formFields, out);
					}
					requireReason(r, out);
				}
				case RECORD -> {
					if (r.record() == null || blank(r.record().schema()) || r.record().match() == null
							|| r.record().match().isEmpty()) {
						out.add(error(id, "A RECORD rule needs record.schema and at least one record.match field."));
					}
					else {
						for (String ref : r.record().match().values()) {
							checkFieldRef(id, ref, formFields, out);
						}
						if (r.record().schema().startsWith("lnp:") && !r.record().match().containsKey("certificateNumber")) {
							out.add(error(id, "A licence check (schema lnp:<TYPE>) must match on certificateNumber."));
						}
						String on = r.record().activeOn();
						if (on != null && !"$today".equals(on)) {
							checkFieldRef(id, on, formFields, out);
						}
					}
					requireReason(r, out);
				}
				case PERSON -> {
					if (r.check() != null || r.record() != null) {
						out.add(warning(id, "A PERSON rule is always checked by an officer; its check/record is ignored."));
					}
				}
			}
			if (missingText(r.source())) {
				out.add(warning(id, "No source: say which law, notice or regulation this condition comes from."));
			}
		}
		for (FieldsNeeded.NeededField f : FieldsNeeded.of(rs)) {
			if (FieldPolicy.isContact(f.field())) {
				out.add(contact(String.join(", ", f.usedBy()), f.field()));
			}
		}
		checkFieldPolicy(rs, out);
		return out;
	}

	/**
	 * Fields the install never allows, and fields that need approval: those must be listed in {@code sensitiveFields}
	 * with a reason, or the rule set is refused. (Name, phone and email are reported above, with their own message.)
	 */
	private static void checkFieldPolicy(RuleSet rs, List<Finding> out) {
		Map<String, String> declared = new java.util.LinkedHashMap<>();
		if (rs.sensitiveFields() != null) {
			for (var s : rs.sensitiveFields()) {
				if (s == null || blank(s.field())) {
					out.add(error(null, "An entry in sensitiveFields has no field."));
				}
				else if (blank(s.reason())) {
					out.add(error(null, "sensitiveFields: say why the rules need '" + s.field() + "' (reason)."));
				}
				else {
					declared.put(ConditionEvaluator.stripRef(s.field()), s.reason());
				}
			}
		}
		Map<String, java.util.Set<String>> read = FieldsNeeded.allPaths(rs);
		read.forEach((field, rules) -> {
			String by = String.join(", ", rules);
			switch (FieldPolicy.kindOf(field)) {
				case NEVER_READ -> {
					if (!FieldPolicy.isContact(field)) {
						out.add(error(by, "Rules may not read '" + field + "': this installation never allows it."));
					}
				}
				case NEEDS_APPROVAL -> {
					if (!declared.containsKey(field)) {
						out.add(error(by, "'" + field + "' looks like an identity number, a home address or location, or a "
								+ "health fact. List it in sensitiveFields with the reason the rules need it; publishing "
								+ "it then needs an approver."));
					}
				}
				case ALLOWED -> {
				}
			}
		});
		for (String field : declared.keySet()) {
			if (!read.containsKey(field)) {
				out.add(warning(null, "sensitiveFields lists '" + field + "', but no rule reads it: remove it."));
			}
		}
	}

	/** The fields of a rule set that need approval and that it reads (after it has passed validation). */
	public static List<String> sensitiveRead(RuleSet rs) {
		return FieldsNeeded.allPaths(rs).keySet().stream()
			.filter(f -> FieldPolicy.kindOf(f) == FieldPolicy.Kind.NEEDS_APPROVAL)
			.toList();
	}

	/** Marks a rule that reads a field the service's form does not have. */
	static final String NOT_IN_FORM = "is not in the service's form.";

	/**
	 * For a host republishing a service: a rule that reads a field the form no longer has (renamed or removed) can
	 * only ever answer "an officer checks", so here it is an error that stops the republish until the rule is fixed.
	 * While a designer is still writing rules it stays a warning.
	 */
	public static List<Finding> strictForm(List<Finding> findings) {
		return findings.stream()
			.map(f -> "WARNING".equals(f.severity()) && f.message().endsWith(NOT_IN_FORM)
					? new Finding("ERROR", f.ruleId(), f.message()
							+ " It was renamed or removed: update the rule before publishing the service.")
					: f)
			.toList();
	}

	/** Stops rules with errors from being run: {@code ELIGIBILITY_RULESET_INVALID} with the first error. */
	public static void requireValid(RuleSet rs) {
		for (Finding f : validate(rs, null)) {
			if ("ERROR".equals(f.severity())) {
				throw new ApiException(400, "ELIGIBILITY_RULESET_INVALID", "The rules have errors; first: "
						+ (f.ruleId() == null ? "" : f.ruleId() + ": ") + f.message());
			}
		}
	}

	public static boolean hasErrors(List<Finding> findings) {
		return findings.stream().anyMatch(f -> "ERROR".equals(f.severity()));
	}

	private static void requireReason(Rule r, List<Finding> out) {
		if (missingText(r.failReason())) {
			out.add(warning(r.id(), "No failReason: a citizen who fails this rule would not be told why."));
		}
		if (missingText(r.nextStep())) {
			out.add(warning(r.id(), "No nextStep: say what the applicant can do if this rule is not met."));
		}
	}

	private static void checkCondition(String id, String where, Condition c, int depth, Set<String> formFields,
			List<Finding> out) {
		if (c == null) {
			out.add(error(id, where + " has an empty condition."));
			return;
		}
		if (depth == MAX_DEPTH + 1) {
			out.add(warning(id, where + " is nested more than " + MAX_DEPTH
					+ " levels deep: split it into separate rules so each result has a clear cause."));
		}
		int groups = (c.all() != null ? 1 : 0) + (c.any() != null ? 1 : 0) + (c.not() != null ? 1 : 0)
				+ (c.anyItem() != null ? 1 : 0) + (c.everyItem() != null ? 1 : 0);
		if (groups > 1) {
			out.add(error(id, where + " mixes all/any/not/anyItem/everyItem in one node."));
			return;
		}
		if (c.anyItem() != null || c.everyItem() != null) {
			var ic = c.anyItem() != null ? c.anyItem() : c.everyItem();
			if (blank(ic.list()) || ic.where() == null) {
				out.add(error(id, where + ": anyItem/everyItem needs a list and a where condition."));
				return;
			}
			checkFieldRef(id, ic.list(), formFields, out);
			checkItemContacts(id, ic.where(), out);
			checkCondition(id, where, ic.where(), depth + 1, itemFields(formFields, ic.list()), out);
			return;
		}
		if (c.all() != null || c.any() != null) {
			List<Condition> children = c.all() != null ? c.all() : c.any();
			if (children.isEmpty()) {
				out.add(error(id, where + " has an empty all/any group."));
			}
			for (Condition child : children) {
				checkCondition(id, where, child, depth + 1, formFields, out);
			}
			return;
		}
		if (c.not() != null) {
			checkCondition(id, where, c.not(), depth + 1, formFields, out);
			return;
		}
		if (blank(c.field())) {
			out.add(error(id, where + " has a condition without a field."));
			return;
		}
		if (c.fn() != null) {
			if (!ConditionEvaluator.FUNCTIONS.contains(c.fn())) {
				out.add(error(id, where + " uses an unknown function '" + c.fn() + "'. Allowed: "
						+ String.join(", ", ConditionEvaluator.FUNCTIONS.stream().sorted().toList()) + "."));
				return;
			}
			if ("sum".equals(c.fn()) && blank(c.of())) {
				out.add(error(id, where + ": 'sum' needs 'of' (the number to add up on each item)."));
			}
			if (FieldPolicy.isContact(c.of())) {
				out.add(contact(id, c.of()));
			}
			if (ConditionEvaluator.UNARY.contains(c.op())) {
				out.add(error(id, where + ": a computed value needs a comparison such as greaterThanOrEqual."));
				return;
			}
			if (c.where() != null) {
				if (!"count".equals(c.fn())) {
					out.add(error(id, where + ": 'where' only works with 'count'."));
				}
				else {
					checkItemContacts(id, c.where(), out);
					checkCondition(id, where, c.where(), depth + 1, itemFields(formFields, c.field()), out);
				}
			}
			if (c.asOf() != null && c.asOf().startsWith("$.")) {
				checkFieldRef(id, c.asOf(), formFields, out);
			}
		}
		if (blank(c.op()) || !ConditionEvaluator.OPERATORS.contains(c.op())) {
			out.add(error(id, where + " uses an unknown operator '" + c.op() + "'. Allowed: "
					+ String.join(", ", ConditionEvaluator.OPERATORS.stream().sorted().toList()) + "."));
			return;
		}
		checkFieldRef(id, c.field(), formFields, out);
		if (ConditionEvaluator.UNARY.contains(c.op())) {
			return;
		}
		Object v = c.value();
		if (v == null) {
			out.add(error(id, where + ": operator '" + c.op() + "' needs a value."));
			return;
		}
		if ("between".equals(c.op()) && !(v instanceof Collection<?> range && range.size() == 2)) {
			out.add(error(id, where + ": 'between' needs a value list of exactly two items [from, to]."));
		}
		if (("in".equals(c.op()) || "notIn".equals(c.op())) && !(v instanceof Collection<?>)) {
			out.add(error(id, where + ": '" + c.op() + "' needs a list of values."));
		}
		if (v instanceof String s && s.startsWith("$.")) {
			checkFieldRef(id, s, formFields, out);
		}
	}

	/** The same rule for the fields of a list's items: a member's name, phone number or email is never read either. */
	private static void checkItemContacts(String id, Condition where, List<Finding> out) {
		Rule onItem = new Rule(id, RuleKind.ANSWER, null, null, null, where, null, null, null, null);
		for (FieldsNeeded.NeededField f : FieldsNeeded.of(new RuleSet(null, null, null, null, null, List.of(onItem), null))) {
			if (FieldPolicy.isContact(f.field())) {
				out.add(contact(id, f.field()));
			}
		}
	}

	private static Finding contact(String id, String field) {
		return error(id, "Rules may not read the applicant's name, phone number or email ('" + field
				+ "'). They say who a person is, not whether they qualify.");
	}

	private static void checkFieldRef(String id, String ref, Set<String> formFields, List<Finding> out) {
		if (formFields == null || ref == null) {
			return;
		}
		String field = ConditionEvaluator.stripRef(ref);
		if (!formFields.contains(field)) {
			out.add(warning(id, "Field '" + field + "' " + NOT_IN_FORM));
		}
	}

	/** Field paths of a list's items, relative to the item ("household.members.age" becomes "age"). */
	private static Set<String> itemFields(Set<String> formFields, String list) {
		if (formFields == null || list == null) {
			return null;
		}
		String prefix = ConditionEvaluator.stripRef(list) + ".";
		Set<String> out = new HashSet<>();
		for (String f : formFields) {
			if (f.startsWith(prefix)) {
				out.add(f.substring(prefix.length()));
			}
		}
		return out;
	}

	private static boolean missingText(Text t) {
		if (t == null) {
			return true;
		}
		Map<String, String> m = t.text();
		return blank(t.key()) && (m == null || m.values().stream().allMatch(RuleSetValidator::blank));
	}

	private static boolean blank(String s) {
		return s == null || s.isBlank();
	}

	private static Finding error(String id, String m) {
		return new Finding("ERROR", id, m);
	}

	private static Finding warning(String id, String m) {
		return new Finding("WARNING", id, m);
	}

	/** Collects dotted field paths from a JSON Schema ({@code properties}, nested objects and array items). */
	public static Set<String> fieldsOf(Map<String, Object> jsonSchema) {
		Set<String> out = new HashSet<>();
		collect(jsonSchema, "", out);
		return out;
	}

	@SuppressWarnings("unchecked")
	private static void collect(Object node, String prefix, Set<String> out) {
		if (!(node instanceof Map<?, ?> map)) {
			return;
		}
		for (String combiner : List.of("allOf", "anyOf", "oneOf")) {
			if (map.get(combiner) instanceof List<?> list) {
				for (Object part : list) {
					collect(part, prefix, out);
					if (part instanceof Map<?, ?> p) {
						collect(p.get("then"), prefix, out);
						collect(p.get("else"), prefix, out);
					}
				}
			}
		}
		collect(map.get("then"), prefix, out);
		collect(map.get("else"), prefix, out);
		if (map.get("properties") instanceof Map<?, ?> props) {
			for (Map.Entry<?, ?> e : props.entrySet()) {
				String path = prefix.isEmpty() ? String.valueOf(e.getKey()) : prefix + "." + e.getKey();
				out.add(path);
				Object child = e.getValue();
				collect(child, path, out);
				if (child instanceof Map<?, ?> c && c.get("items") instanceof Map<?, ?> items) {
					collect(items, path, out);
				}
			}
		}
	}
}
