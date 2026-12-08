package org.egov.eligibility;

import org.egov.eligibility.engine.RuleSetValidator;
import org.egov.eligibility.dto.Model.AppliesTo;
import org.egov.eligibility.dto.Model.Condition;
import org.egov.eligibility.dto.Model.Finding;
import org.egov.eligibility.dto.Model.RecordCheck;
import org.egov.eligibility.dto.Model.Rule;
import org.egov.eligibility.dto.Model.RuleKind;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.dto.Model.Text;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RuleSetValidatorTest {

	private static Text t(String en) {
		return new Text(null, Map.of("en", en));
	}

	private static Condition leaf(String f, String op, Object v) {
		return new Condition(f, op, v, null, null, null);
	}

	private static RuleSet rs(Rule... rules) {
		return new RuleSet("C", 1, null, null, new AppliesTo("LNP", "S"), List.of(rules), null);
	}

	private static List<String> messages(List<Finding> f) {
		return f.stream().map(x -> x.severity() + " " + x.message()).toList();
	}

	@Test
	void aCompleteRuleSetHasNoErrors() {
		Rule ok = new Rule("A", RuleKind.ANSWER, t("Age"), t("Law X s.1"), null, leaf("age", "greaterThanOrEqual", 18),
				null, t("Too young"), t("Apply later"), null);
		assertThat(RuleSetValidator.validate(rs(ok), Set.of("age"))).isEmpty();
	}

	@Test
	void rulesMayNotReadTheApplicantsNamePhoneOrEmail() {
		Rule phone = new Rule("P", RuleKind.ANSWER, t("Has a local number"), t("s"), null,
				leaf("owner.mobileNumber", "startsWith", "+258"), null, t("r"), t("n"), null);
		Rule business = new Rule("B", RuleKind.ANSWER, t("Business named"), t("s"), null,
				leaf("businessName", "isNotEmpty", null), null, t("r"), t("n"), null);
		var f = RuleSetValidator.validate(rs(phone, business), null);
		assertThat(messages(f)).anyMatch(m -> m.startsWith("ERROR") && m.contains("owner.mobileNumber"))
			.noneMatch(m -> m.contains("businessName"));
	}

	@Test
	void rulesMayNotReadAContactFieldOfAListItemEither() {
		Rule any = answer("I", new Condition(null, null, null, null, null, null, null, null, null, null,
				new org.egov.eligibility.dto.Model.ItemCondition("members", leaf("mobileNumber", "isNotEmpty", null)), null));
		Rule count = answer("J", fnLeaf("members", "count", null, "greaterThan", 0, leaf("email", "isNotEmpty", null)));
		assertThat(messages(RuleSetValidator.validate(rs(any, count), null)))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("'mobileNumber'"))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("'email'"));
	}

	@Test
	void structuralMistakesAreErrors() {
		Rule noCheck = new Rule("A", RuleKind.ANSWER, t("x"), t("s"), null, null, null, t("r"), t("n"), null);
		Rule badRecord = new Rule("B", RuleKind.RECORD, t("x"), t("s"), null, null, new RecordCheck(null, null, null,
				null), t("r"), t("n"), null);
		Rule dup = new Rule("A", RuleKind.PERSON, t("x"), t("s"), null, null, null, null, null, null);
		Rule badBetween = new Rule("C", RuleKind.ANSWER, t("x"), t("s"), null, leaf("n", "between", List.of(1)), null,
				t("r"), t("n"), null);
		Rule noLabel = new Rule("D", RuleKind.PERSON, null, t("s"), null, null, null, null, null, null);
		var f = RuleSetValidator.validate(rs(noCheck, badRecord, dup, badBetween, noLabel), null);
		assertThat(RuleSetValidator.hasErrors(f)).isTrue();
		assertThat(messages(f)).anyMatch(m -> m.contains("needs a check"))
			.anyMatch(m -> m.contains("record.schema"))
			.anyMatch(m -> m.contains("Duplicate"))
			.anyMatch(m -> m.contains("exactly two"))
			.anyMatch(m -> m.contains("no label"));
	}

	@Test
	void fieldsNotInTheFormAndDeepNestingAreWarnings() {
		Condition deep = new Condition(null, null, null, List.of(new Condition(null, null, null, List.of(
				new Condition(null, null, null, List.of(leaf("a", "isNotEmpty", null)), null, null)), null, null)),
				null, null);
		Rule r = new Rule("A", RuleKind.ANSWER, t("x"), t("s"), null, deep, null, t("r"), t("n"), null);
		Rule r2 = new Rule("B", RuleKind.ANSWER, t("x"), t("s"), null, leaf("typo", "equals", 1), null, t("r"),
				t("n"), null);
		var f = RuleSetValidator.validate(rs(r, r2), Set.of("a"));
		assertThat(RuleSetValidator.hasErrors(f)).isFalse();
		assertThat(messages(f)).anyMatch(m -> m.startsWith("WARNING") && m.contains("nested"))
			.anyMatch(m -> m.startsWith("WARNING") && m.contains("'typo' is not in the service's form"));
	}

	@Test
	void mistakesDeepInsideAConditionAreFoundToo() {
		Condition deep = leaf("a", "noSuchOperator", 1);
		for (int i = 0; i < 5; i++) {
			deep = new Condition(null, null, null, List.of(deep), null, null);
		}
		Condition empty = new Condition(null, null, null, java.util.Collections.singletonList(null), null, null);
		assertThat(messages(RuleSetValidator.validate(rs(answer("A", deep), answer("B", empty),
				answer("C", fnLeaf("members", "sum", "phone", "lessThan", 1, null))), null)))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("unknown operator"))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("empty condition"))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("'phone'"));
	}

	@Test
	void rulesWithErrorsAreNeverRun(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
		java.nio.file.Files.writeString(dir.resolve("bad.json"),
				"{\"code\":\"BAD\",\"version\":1,\"appliesTo\":{\"serviceCode\":\"S\"},\"rules\":[]}");
		var store = new org.egov.eligibility.repository.FileRuleSetStore(new tools.jackson.databind.ObjectMapper(), List.of(), dir);
		var engine = new org.egov.eligibility.engine.EligibilityEngine(null, java.time.Clock.systemUTC());
		var answer = new org.egov.eligibility.controller.StudioPluginController(store, engine, "test").plugin(null,
				new org.egov.eligibility.controller.StudioPluginController.PluginRequest(null, null, Map.of("ruleSetCode", "BAD"),
						Map.of(), null, null, null));
		assertThat(answer.getBody().data()).as("no rules must not mean eligible").containsEntry("outcome", "NOT_CHECKED")
			.containsEntry("error", "ELIGIBILITY_RULESET_INVALID");
	}

	@Test
	void formFieldsAreReadFromNestedSchemas() {
		Map<String, Object> schema = Map.of("properties", Map.of(
				"a", Map.of("type", "string"),
				"b", Map.of("type", "object", "properties", Map.of("c", Map.of("type", "integer"))),
				"list", Map.of("type", "array", "items", Map.of("properties", Map.of("d", Map.of())))),
				"allOf", List.of(Map.of("then", Map.of("properties", Map.of("e", Map.of())))));
		assertThat(RuleSetValidator.fieldsOf(schema)).contains("a", "b", "b.c", "list", "list.d", "e");
	}

	private static Rule answer(String id, Condition check) {
		return new Rule(id, RuleKind.ANSWER, t("x"), t("s"), null, check, null, t("r"), t("n"), null);
	}

	private static Condition fnLeaf(String field, String fn, String of, String op, Object value, Condition where) {
		return new Condition(field, op, value, fn, of, null, where, null, null, null, null, null);
	}

	@Test
	void calculatedValuesAndListConditionsAreCheckedToo() {
		Set<String> form = Set.of("dob", "members", "members.ableToWork", "members.income");
		Condition every = new Condition(null, null, null, null, null, null, null, null, null, null, null,
				new org.egov.eligibility.dto.Model.ItemCondition("members", leaf("ableToWork", "isFalse", null)));
		var good = RuleSetValidator.validate(rs(answer("A", fnLeaf("dob", "ageYears", null, "greaterThanOrEqual", 60,
				null)), answer("B", every), answer("C", fnLeaf("members", "sum", "income", "lessThan", 1000, null))), form);
		assertThat(good).isEmpty();
		var bad = RuleSetValidator.validate(rs(
				answer("D", fnLeaf("dob", "ageInMonths", null, "greaterThan", 1, null)),
				answer("E", fnLeaf("members", "sum", null, "lessThan", 1000, null)),
				answer("F", fnLeaf("dob", "ageYears", null, "isEmpty", null, null)),
				answer("G", fnLeaf("dob", "ageYears", null, "greaterThan", 1, leaf("x", "isTrue", null))),
				answer("H", new Condition(null, null, null, null, null, null, null, null, null, null,
						new org.egov.eligibility.dto.Model.ItemCondition("members", leaf("canWalk", "isTrue", null)),
						null))), form);
		assertThat(messages(bad)).anyMatch(m -> m.startsWith("ERROR") && m.contains("unknown function"))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("needs 'of'"))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("needs a comparison"))
			.anyMatch(m -> m.startsWith("ERROR") && m.contains("only works with 'count'"))
			.anyMatch(m -> m.startsWith("WARNING") && m.contains("'canWalk' is not in the service's form"));
	}
}
