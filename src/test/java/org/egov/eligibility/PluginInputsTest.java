package org.egov.eligibility;

import java.util.List;
import java.util.Map;

import org.egov.eligibility.dto.Model.AppliesTo;
import org.egov.eligibility.dto.Model.Condition;
import org.egov.eligibility.dto.Model.Rule;
import org.egov.eligibility.dto.Model.RuleKind;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.dto.Model.Text;
import org.egov.eligibility.controller.StudioPluginController;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What the plug-in takes from a host's request: only declared answers, and the caller's access for look-ups only. */
class PluginInputsTest {

	private static Text t(String en) {
		return new Text(null, Map.of("en", en));
	}

	private static final RuleSet RULES = new RuleSet("R", 1, null, null, new AppliesTo("STUDIO", "S"), List.of(
			new Rule("A", RuleKind.ANSWER, t("Age"), t("s"), null,
					new Condition("applicant.dob", "isNotEmpty", null, null, null, null), null, t("r"), t("n"), null),
			new Rule("B", RuleKind.ANSWER, t("District"), t("s"), null,
					new Condition("address.district", "isNotEmpty", null, null, null, null), null, t("r"), t("n"), null)),
			null);

	@Test
	void onlyTheFieldsTheRulesDeclareAreKept() {
		Map<String, Object> application = Map.of(
				"serviceDetails", Map.of("applicant", Map.of("dob", "1950-01-01", "fatherName", "X", "income", 5),
						"bankAccount", "123", "notes", "free text"),
				"address", Map.of("district", "D1", "street", "Main road 4"));
		Map<String, Object> kept = StudioPluginController.answersFrom(application, Map.of("extra", "y"), RULES);
		assertThat(kept).isEqualTo(Map.of("applicant", Map.of("dob", "1950-01-01"), "address", Map.of("district", "D1")));
	}

	@Test
	void theAnswerInAnOfficerRulesWhenIsKept() {
		RuleSet rules = new RuleSet("R", 1, null, null, new AppliesTo("STUDIO", "S"), List.of(
				new Rule("P", RuleKind.PERSON, t("Officer visits a shop"), t("s"),
						new Condition("type", "equals", "SHOP", null, null, null), null, null, null, null, null)), null);
		assertThat(StudioPluginController.answersFrom(Map.of("serviceDetails", Map.of("type", "HOME", "other", 1)), null,
				rules)).isEqualTo(Map.of("type", "HOME"));
	}

	@Test
	void callersAccessComesFromTheHeaderOrTheRequestInfoTokenAndNothingElse() {
		assertThat(StudioPluginController.accessOf("Bearer h", Map.of("authToken", "t"))).isEqualTo("Bearer h");
		assertThat(StudioPluginController.accessOf(null, Map.of("authToken", "t",
				"userInfo", Map.of("name", "N", "mobileNumber", "9"))))
			.isEqualTo("Bearer t");
		assertThat(StudioPluginController.accessOf(null, Map.of("authToken", "Bearer t"))).isEqualTo("Bearer t");
		assertThat(StudioPluginController.accessOf(null, Map.of("userInfo", Map.of("name", "N")))).isNull();
		assertThat(StudioPluginController.accessOf(null, null)).isNull();
	}
}
