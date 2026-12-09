package org.egov.eligibility.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.egov.eligibility.dto.Model.Condition;
import org.egov.eligibility.dto.Model.ItemCondition;
import org.egov.eligibility.dto.Model.Question;
import org.egov.eligibility.dto.Model.Rule;
import org.egov.eligibility.dto.Model.RuleKind;
import org.egov.eligibility.dto.Model.RuleSet;

/**
 * Lists the answers a rule set reads, so a caller can send exactly those and nothing more. Studio removes applicant
 * details before every plug-in call; with this list it can pass in only the fields the rules use, and the rule set
 * says which of them are personal (as declared in its {@code questions}).
 *
 * <p>A list condition ({@code anyItem}, {@code everyItem}, {@code count}, {@code sum}) needs the whole list, so the
 * list's path is reported, not its items' fields. A {@code PERSON} rule reads only the answers in its
 * {@code when}.
 */
public final class FieldsNeeded {

	private FieldsNeeded() {
	}

	/** One answer a rule set reads: its path, whether the rule set marks it personal, and which rules use it. */
	public record NeededField(String field, boolean personal, List<String> usedBy) {
	}

	public static List<NeededField> of(RuleSet ruleSet) {
		Map<String, Set<String>> usedBy = new LinkedHashMap<>();
		if (ruleSet != null && ruleSet.rules() != null) {
			for (Rule r : ruleSet.rules()) {
				if (r == null) {
					continue;
				}
				String id = r.id();
				walk(r.when(), id, usedBy);
				if (r.kind() == RuleKind.PERSON) {
					continue;
				}
				walk(r.check(), id, usedBy);
				if (r.record() != null) {
					if (r.record().match() != null) {
						r.record().match().values().forEach(v -> add(ConditionEvaluator.stripRef(v), id, usedBy));
					}
					if (!"$today".equals(r.record().activeOn())) {
						add(ConditionEvaluator.stripRef(r.record().activeOn()), id, usedBy);
					}
				}
			}
		}
		Map<String, Question> questions = ruleSet == null || ruleSet.questions() == null ? Map.of()
				: ruleSet.questions();
		List<NeededField> out = new ArrayList<>();
		usedBy.forEach((field, rules) -> {
			Question q = questions.get(field);
			boolean personal = q != null && Boolean.TRUE.equals(q.personal());
			out.add(new NeededField(field, personal, List.copyOf(rules)));
		});
		return out;
	}

	/**
	 * Every field path the rules read, including the fields of list items, written as {@code list.itemField} (for
	 * example {@code householdMembers.disability}), each with the rules that read it. Used to check the field policy;
	 * {@link #of} stays the list a caller sends.
	 */
	public static Map<String, Set<String>> allPaths(RuleSet ruleSet) {
		Map<String, Set<String>> usedBy = new LinkedHashMap<>();
		if (ruleSet == null || ruleSet.rules() == null) {
			return usedBy;
		}
		for (NeededField f : of(ruleSet)) {
			usedBy.computeIfAbsent(f.field(), k -> new LinkedHashSet<>()).addAll(f.usedBy());
		}
		for (Rule r : ruleSet.rules()) {
			if (r != null) {
				items(r.when(), r.id(), usedBy);
				if (r.kind() != RuleKind.PERSON) {
					items(r.check(), r.id(), usedBy);
				}
			}
		}
		return usedBy;
	}

	/** Adds the item fields read inside list conditions, prefixed with the list's path. */
	private static void items(Condition c, String ruleId, Map<String, Set<String>> usedBy) {
		if (c == null) {
			return;
		}
		if (c.all() != null) {
			c.all().forEach(child -> items(child, ruleId, usedBy));
		}
		if (c.any() != null) {
			c.any().forEach(child -> items(child, ruleId, usedBy));
		}
		items(c.not(), ruleId, usedBy);
		ItemCondition list = c.anyItem() != null ? c.anyItem() : c.everyItem();
		if (list != null && list.list() != null) {
			prefixed(ConditionEvaluator.stripRef(list.list()), list.where(), ruleId, usedBy);
		}
		if (c.fn() != null && c.field() != null) {
			String listPath = ConditionEvaluator.stripRef(c.field());
			if (c.of() != null && !c.of().isBlank()) {
				add(listPath + "." + c.of(), ruleId, usedBy);
			}
			prefixed(listPath, c.where(), ruleId, usedBy);
		}
	}

	private static void prefixed(String listPath, Condition where, String ruleId, Map<String, Set<String>> usedBy) {
		if (where == null) {
			return;
		}
		Rule onItem = new Rule(ruleId, RuleKind.ANSWER, null, null, null, where, null, null, null, null);
		for (Map.Entry<String, Set<String>> e : allPaths(new RuleSet(null, null, null, null, null, List.of(onItem), null))
			.entrySet()) {
			add(listPath + "." + e.getKey(), ruleId, usedBy);
		}
	}

	private static void walk(Condition c, String ruleId, Map<String, Set<String>> usedBy) {
		if (c == null) {
			return;
		}
		if (c.all() != null) {
			c.all().forEach(child -> walk(child, ruleId, usedBy));
			return;
		}
		if (c.any() != null) {
			c.any().forEach(child -> walk(child, ruleId, usedBy));
			return;
		}
		if (c.not() != null) {
			walk(c.not(), ruleId, usedBy);
			return;
		}
		ItemCondition items = c.anyItem() != null ? c.anyItem() : c.everyItem();
		if (items != null) {
			// The item fields inside "where" are read from each item, so the whole list is what is needed.
			add(ConditionEvaluator.stripRef(items.list()), ruleId, usedBy);
			return;
		}
		if (c.field() != null) {
			add(ConditionEvaluator.stripRef(c.field()), ruleId, usedBy);
		}
		addRef(c.asOf(), ruleId, usedBy);
		if (c.value() instanceof String s) {
			addRef(s, ruleId, usedBy);
		}
		else if (c.value() instanceof List<?> list) {
			for (Object v : list) {
				if (v instanceof String s) {
					addRef(s, ruleId, usedBy);
				}
			}
		}
	}

	/** Adds a {@code $.field} reference; {@code $today} and plain values are not answers. */
	private static void addRef(String ref, String ruleId, Map<String, Set<String>> usedBy) {
		if (ref != null && ref.startsWith("$.")) {
			add(ConditionEvaluator.stripRef(ref), ruleId, usedBy);
		}
	}

	private static void add(String field, String ruleId, Map<String, Set<String>> usedBy) {
		if (field == null || field.isBlank()) {
			return;
		}
		usedBy.computeIfAbsent(field, k -> new LinkedHashSet<>()).add(ruleId);
	}
}
