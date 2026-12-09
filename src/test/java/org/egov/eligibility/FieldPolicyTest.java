package org.egov.eligibility;

import java.util.List;
import java.util.Map;

import org.egov.eligibility.dto.Model.AppliesTo;
import org.egov.eligibility.dto.Model.Condition;
import org.egov.eligibility.dto.Model.ItemCondition;
import org.egov.eligibility.dto.Model.Rule;
import org.egov.eligibility.dto.Model.RuleKind;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.dto.Model.SensitiveField;
import org.egov.eligibility.dto.Model.Text;
import org.egov.eligibility.engine.FieldPolicy;
import org.egov.eligibility.engine.FieldPolicy.Kind;
import org.egov.eligibility.engine.RuleSetValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Which fields a rule may read: never (name, phone, email, install list), with approval, or freely. */
class FieldPolicyTest {

	@AfterEach
	void reset() {
		FieldPolicy.install(null, null);
	}

	@Test
	void identityAddressAndHealthFieldsNeedApprovalAreaFieldsDoNot() {
		for (String f : List.of("nationalIdNumber", "applicant.passportNo", "idNumber", "taxId", "address", "homeAddress",
				"address.street", "address.houseNumber", "address.pincode", "location.latitude", "disabilityPercent",
				"healthCondition", "members.isPregnant", "medicalCertificate.diagnosis", "hivStatus")) {
			assertThat(FieldPolicy.kindOf(f)).as(f).isEqualTo(Kind.NEEDS_APPROVAL);
		}
		for (String f : List.of("address.district", "address.locality", "address.ward", "address.city", "originDistrict",
				"householdRegistryId", "transporterRegNo", "applicantDateOfBirth", "businessName", "calibratedScales", "archivedRecords")) {
			assertThat(FieldPolicy.kindOf(f)).as(f).isEqualTo(Kind.ALLOWED);
		}
		for (String f : List.of("mobileNumber", "owner.emailAddress", "applicant.name")) {
			assertThat(FieldPolicy.kindOf(f)).as(f).isEqualTo(Kind.NEVER_READ);
		}
	}

	@Test
	void theInstallCanAddFieldsToEitherList() {
		FieldPolicy.install("religion, caste", "nuit");
		assertThat(FieldPolicy.kindOf("applicant.religion")).isEqualTo(Kind.NEVER_READ);
		assertThat(FieldPolicy.kindOf("NUIT")).isEqualTo(Kind.NEEDS_APPROVAL);
		Map<String, Object> kept = FieldPolicy.withoutNeverRead(Map.of("caste", "x", "age", 70,
				"members", List.of(Map.of("religion", "y", "age", 9))));
		assertThat(kept).containsOnlyKeys("age", "members");
		assertThat(kept.get("members")).isEqualTo(List.of(Map.of("age", 9)));
		assertThat(RuleSetValidator.validate(rules(null, answer("A", leaf("religion"))), null))
			.anyMatch(f -> f.severity().equals("ERROR") && f.message().contains("never allows"));
	}

	@Test
	void aRuleSetMustListEachSensitiveFieldWithAReason() {
		Rule id = answer("A", leaf("nationalIdNumber"));
		assertThat(RuleSetValidator.validate(rules(null, id), null))
			.anyMatch(f -> f.severity().equals("ERROR") && f.message().contains("'nationalIdNumber'") && f.message().contains("sensitiveFields"));
		assertThat(RuleSetValidator.validate(rules(List.of(new SensitiveField("nationalIdNumber", " ")), id), null))
			.anyMatch(f -> f.severity().equals("ERROR") && f.message().contains("say why"));
		var ok = RuleSetValidator.validate(rules(List.of(new SensitiveField("nationalIdNumber", "Required by law s.2")), id), null);
		assertThat(ok).noneMatch(f -> f.severity().equals("ERROR"));
		assertThat(RuleSetValidator.sensitiveRead(rules(null, id))).containsExactly("nationalIdNumber");
		// Listed but not read: a warning, so the list stays honest.
		assertThat(RuleSetValidator.validate(rules(List.of(new SensitiveField("passportNo", "x")), answer("B", leaf("age"))), null))
			.anyMatch(f -> f.severity().equals("WARNING") && f.message().contains("'passportNo'"));
	}

	@Test
	void aSensitiveFieldInsideAListItemCountsToo() {
		Condition anyDisabled = new Condition(null, null, null, null, null, null, null, null, null, null,
				new ItemCondition("householdMembers", leaf("disability")), null);
		Rule r = answer("A", anyDisabled);
		assertThat(RuleSetValidator.validate(rules(null, r), null))
			.anyMatch(f -> f.severity().equals("ERROR") && f.message().contains("'householdMembers.disability'"));
		assertThat(RuleSetValidator.validate(rules(List.of(new SensitiveField("householdMembers.disability", "Programme for disabled members")), r), null))
			.noneMatch(f -> f.severity().equals("ERROR"));
	}

	@Test
	void theExampleRuleSetsReadNoFieldThatNeedsApproval() {
		// Checked here so a change to the word lists never silently breaks the examples (ExampleRuleSetsTest runs them).
		for (String f : List.of("ableToWork", "applicantDateOfBirth", "householdMembers", "householdRegistryId",
				"destinationPremisesType", "fromRestrictedZone", "movementCategory.selected", "transporterType",
				"calibratedScales", "raisedDryStorage", "traceabilityRecordsKept")) {
			assertThat(FieldPolicy.kindOf(f)).as(f).isEqualTo(Kind.ALLOWED);
		}
	}

	private static Condition leaf(String field) {
		return new Condition(field, "isNotEmpty", null, null, null, null);
	}

	private static Rule answer(String id, Condition check) {
		return new Rule(id, RuleKind.ANSWER, t("label"), t("source"), null, check, null, t("reason"), t("next"), null);
	}

	private static RuleSet rules(List<SensitiveField> sensitive, Rule... r) {
		return new RuleSet("C", 1, null, null, new AppliesTo("STUDIO", "S"), List.of(r), null, sensitive, null);
	}

	private static Text t(String s) {
		return new Text(null, Map.of("en", s));
	}
}
