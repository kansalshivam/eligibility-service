package org.egov.eligibility;

import org.egov.eligibility.engine.ConditionEvaluator;
import org.egov.eligibility.engine.ConditionEvaluator.Tri;
import org.egov.eligibility.dto.Model.Condition;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ConditionEvaluatorTest {

	private final ConditionEvaluator ev = new ConditionEvaluator(LocalDate.parse("2026-11-28"));

	private static Condition leaf(String field, String op, Object value) {
		return new Condition(field, op, value, null, null, null);
	}

	private Tri eval(Condition c, Map<String, Object> answers) {
		return ev.evaluate(c, answers).value();
	}

	@Test
	void equalsComparesNumbersAsNumbersAndTextAsText() {
		assertThat(eval(leaf("n", "equals", 5), Map.of("n", "5.0"))).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("s", "equals", "NO"), Map.of("s", "NO"))).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("s", "equals", "NO"), Map.of("s", "no"))).isEqualTo(Tri.FALSE);
		assertThat(eval(leaf("s", "notEquals", "NO"), Map.of("s", "YES"))).isEqualTo(Tri.TRUE);
	}

	@Test
	void inclusiveAndExclusiveBoundsAreExplicit() {
		Map<String, Object> five = Map.of("n", 5);
		assertThat(eval(leaf("n", "lessThan", 5), five)).isEqualTo(Tri.FALSE);
		assertThat(eval(leaf("n", "lessThanOrEqual", 5), five)).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("n", "greaterThan", 5), five)).isEqualTo(Tri.FALSE);
		assertThat(eval(leaf("n", "greaterThanOrEqual", 5), five)).isEqualTo(Tri.TRUE);
		// "between 1 and 5" includes both ends, so 5 can never be read two ways.
		assertThat(eval(leaf("n", "between", List.of(1, 5)), five)).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("n", "between", List.of(1, 5)), Map.of("n", 6))).isEqualTo(Tri.FALSE);
	}

	@Test
	void datesCompareAsDatesIncludingToday() {
		Map<String, Object> a = Map.of("d", "2026-12-01");
		assertThat(eval(leaf("d", "greaterThan", "$today"), a)).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("d", "lessThan", "2026-11-30"), a)).isEqualTo(Tri.FALSE);
		assertThat(eval(leaf("d", "greaterThanOrEqual", "$.other"), Map.of("d", "2026-12-01", "other", "2026-12-01")))
			.isEqualTo(Tri.TRUE);
	}

	@Test
	void missingAnswerIsUnknownNotFalse() {
		var e = ev.evaluate(leaf("fromRestrictedZone", "equals", "NO"), Map.of());
		assertThat(e.value()).isEqualTo(Tri.UNKNOWN);
		assertThat(e.fieldsMissing()).containsExactly("fromRestrictedZone");
	}

	@Test
	void emptinessIsDecidableWithoutAnAnswer() {
		assertThat(eval(leaf("x", "isEmpty", null), Map.of())).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("x", "isNotEmpty", null), Map.of("x", "a"))).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("x", "isNotEmpty", null), Map.of("x", "  "))).isEqualTo(Tri.FALSE);
	}

	@Test
	void inAndContainsWorkOnSingleAndMultiSelectAnswers() {
		assertThat(eval(leaf("t", "in", List.of("A", "B")), Map.of("t", "B"))).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("t", "notIn", List.of("A", "B")), Map.of("t", "C"))).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("t", "in", List.of("A", "B")), Map.of("t", List.of("A", "B")))).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("t", "in", List.of("A", "B")), Map.of("t", List.of("A", "C")))).isEqualTo(Tri.FALSE);
		assertThat(eval(leaf("sel", "contains", "slaughter.pigs"),
				Map.of("sel", List.of("breeding.cattle", "slaughter.pigs")))).isEqualTo(Tri.TRUE);
	}

	@Test
	void notInFailsWhenAnyChosenOptionIsInTheList() {
		assertThat(eval(leaf("t", "notIn", List.of("A", "B")), Map.of("t", List.of("C", "A")))).isEqualTo(Tri.FALSE);
		assertThat(eval(leaf("t", "notIn", List.of("A", "B")), Map.of("t", List.of("C", "D")))).isEqualTo(Tri.TRUE);
	}

	@Test
	void aListComparedWithOneValueIsUnknown() {
		assertThat(eval(leaf("t", "equals", "A"), Map.of("t", List.of("A")))).isEqualTo(Tri.UNKNOWN);
		assertThat(eval(leaf("t", "notEquals", "A"), Map.of("t", List.of("A")))).isEqualTo(Tri.UNKNOWN);
	}

	@Test
	void nestedPathsAndBooleans() {
		Map<String, Object> answers = Map.of("movementCategory", Map.of("selected", List.of("slaughter.cattle")),
				"declaration", true, "yes", "yes");
		assertThat(eval(leaf("movementCategory.selected", "contains", "slaughter.cattle"), answers))
			.isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("declaration", "isTrue", null), answers)).isEqualTo(Tri.TRUE);
		assertThat(eval(leaf("yes", "isFalse", null), answers)).isEqualTo(Tri.FALSE);
	}

	@Test
	void threeValuedGroups() {
		Condition known = leaf("a", "equals", 1);
		Condition unknown = leaf("missing", "equals", 1);
		Condition falseOne = leaf("a", "equals", 2);
		Map<String, Object> answers = Map.of("a", 1);
		assertThat(eval(new Condition(null, null, null, List.of(known, unknown), null, null), answers))
			.isEqualTo(Tri.UNKNOWN);
		assertThat(eval(new Condition(null, null, null, List.of(falseOne, unknown), null, null), answers))
			.isEqualTo(Tri.FALSE);
		assertThat(eval(new Condition(null, null, null, null, List.of(known, unknown), null), answers))
			.isEqualTo(Tri.TRUE);
		assertThat(eval(new Condition(null, null, null, null, List.of(falseOne, unknown), null), answers))
			.isEqualTo(Tri.UNKNOWN);
		assertThat(eval(new Condition(null, null, null, null, null, unknown), answers)).isEqualTo(Tri.UNKNOWN);
		assertThat(eval(new Condition(null, null, null, null, null, falseOne), answers)).isEqualTo(Tri.TRUE);
	}

	private static Condition fn(String field, String fn, String op, Object value) {
		return new Condition(field, op, value, fn, null, null, null, null, null, null, null, null);
	}

	@Test
	void ageInWholeYearsFromDateOfBirth() {
		// today = 2026-11-28
		assertThat(eval(fn("dob", "ageYears", "greaterThanOrEqual", 60), Map.of("dob", "1966-11-28")))
			.as("60th birthday today").isEqualTo(Tri.TRUE);
		assertThat(eval(fn("dob", "ageYears", "greaterThanOrEqual", 60), Map.of("dob", "1966-11-29")))
			.as("one day short").isEqualTo(Tri.FALSE);
		assertThat(eval(fn("dob", "ageYears", "lessThan", 5), Map.of("dob", "2024-02-29"))).isEqualTo(Tri.TRUE);
		assertThat(eval(fn("dob", "ageYears", "greaterThanOrEqual", 60), Map.of())).as("no date").isEqualTo(Tri.UNKNOWN);
		Condition onDate = new Condition("dob", "greaterThanOrEqual", 18, "ageYears", null, "$.applicationDate", null,
				null, null, null, null, null);
		assertThat(eval(onDate, Map.of("dob", "2008-12-01", "applicationDate", "2026-12-01"))).isEqualTo(Tri.TRUE);
	}

	@Test
	void daysSinceAndUntil() {
		assertThat(eval(fn("d", "daysSince", "lessThanOrEqual", 30), Map.of("d", "2026-10-29"))).isEqualTo(Tri.TRUE);
		assertThat(eval(fn("d", "daysSince", "lessThanOrEqual", 30), Map.of("d", "2026-10-28"))).isEqualTo(Tri.FALSE);
		assertThat(eval(fn("d", "daysUntil", "greaterThanOrEqual", 7), Map.of("d", "2026-12-05"))).isEqualTo(Tri.TRUE);
	}

	private static final Map<String, Object> HOUSEHOLD = Map.of("members", List.of(
			Map.of("dob", "1950-01-01", "ableToWork", false, "income", 100),
			Map.of("dob", "2023-06-01", "ableToWork", false, "income", 0),
			Map.of("dob", "1990-01-01", "ableToWork", true, "income", 900)));

	@Test
	void countAndSumOverAList() {
		assertThat(eval(fn("members", "count", "equals", 3), HOUSEHOLD)).isEqualTo(Tri.TRUE);
		Condition childrenUnder5 = new Condition("members", "greaterThanOrEqual", 1, "count", null, null,
				fn("dob", "ageYears", "lessThan", 5), null, null, null, null, null);
		assertThat(eval(childrenUnder5, HOUSEHOLD)).isEqualTo(Tri.TRUE);
		Condition total = new Condition("members", "lessThanOrEqual", 1000, "sum", "income", null, null, null, null,
				null, null, null);
		assertThat(eval(total, HOUSEHOLD)).isEqualTo(Tri.TRUE);
		Condition totalTooLow = new Condition("members", "lessThan", 1000, "sum", "income", null, null, null, null,
				null, null, null);
		assertThat(eval(totalTooLow, HOUSEHOLD)).isEqualTo(Tri.FALSE);
	}

	@Test
	void sumWithAMissingItemValueIsUnknown() {
		Map<String, Object> h = Map.of("members", List.of(Map.of("income", 100), Map.of()));
		var e = ev.evaluate(new Condition("members", "lessThan", 1000, "sum", "income", null, null, null, null, null,
				null, null), h);
		assertThat(e.value()).isEqualTo(Tri.UNKNOWN);
		assertThat(e.fieldsMissing()).contains("members.income");
	}

	@Test
	void anyAndEveryItem() {
		var nobodyWorks = new Condition(null, null, null, null, null, null, null, null, null, null, null,
				new org.egov.eligibility.dto.Model.ItemCondition("members", leaf("ableToWork", "isFalse", null)));
		assertThat(eval(nobodyWorks, HOUSEHOLD)).isEqualTo(Tri.FALSE);
		var someoneOver60 = new Condition(null, null, null, null, null, null, null, null, null, null,
				new org.egov.eligibility.dto.Model.ItemCondition("members", fn("dob", "ageYears", "greaterThanOrEqual", 60)),
				null);
		assertThat(eval(someoneOver60, HOUSEHOLD)).isEqualTo(Tri.TRUE);
		assertThat(eval(nobodyWorks, Map.of("members", List.of()))).as("every over empty list").isEqualTo(Tri.TRUE);
		assertThat(eval(someoneOver60, Map.of("members", List.of()))).as("any over empty list").isEqualTo(Tri.FALSE);
		var e = ev.evaluate(nobodyWorks, Map.of());
		assertThat(e.value()).as("no list").isEqualTo(Tri.UNKNOWN);
		assertThat(e.fieldsMissing()).contains("members");
		var partly = ev.evaluate(nobodyWorks, Map.of("members", List.of(Map.of("ableToWork", false), Map.of())));
		assertThat(partly.value()).as("one member unanswered").isEqualTo(Tri.UNKNOWN);
		assertThat(partly.fieldsMissing()).contains("members.ableToWork");
	}

	@Test
	void wrongTypeForAnOrderingIsUnknown() {
		assertThat(eval(leaf("n", "greaterThan", 3), Map.of("n", "abc"))).isEqualTo(Tri.UNKNOWN);
	}
}
