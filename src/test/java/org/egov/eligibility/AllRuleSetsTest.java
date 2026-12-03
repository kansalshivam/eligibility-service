package org.egov.eligibility;

import org.egov.eligibility.engine.EligibilityEngine;
import org.egov.eligibility.engine.RuleSetValidator;
import org.egov.eligibility.facts.RecordLookup;
import org.egov.eligibility.facts.RecordLookup.Caller;
import org.egov.eligibility.model.Model.CheckResult;
import org.egov.eligibility.model.Model.Mode;
import org.egov.eligibility.model.Model.Outcome;
import org.egov.eligibility.model.Model.RuleSet;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every rule set shipped with the service: publishable, pointing only at fields the licence's real form has,
 * unique per service, and safe to run on an empty application (nothing silently passes).
 */
class AllRuleSetsTest {

	private static final ObjectMapper JSON = JsonMapper.builder().build();

	private static List<RuleSet> all() throws Exception {
		List<RuleSet> out = new ArrayList<>();
		for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath:rulesets/**/*.json")) {
			try (InputStream in = r.getInputStream()) {
				out.add(JSON.readValue(in, RuleSet.class));
			}
		}
		return out;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> form(String serviceCode) throws Exception {
		try (InputStream in = AllRuleSetsTest.class.getResourceAsStream("/forms/" + serviceCode + ".form-schema.json")) {
			if (in == null) {
				return null;
			}
			Map<String, Object> f = JSON.readValue(in, new TypeReference<Map<String, Object>>() {
			});
			return f.containsKey("schema") ? (Map<String, Object>) f.get("schema") : f;
		}
	}

	@Test
	void all29MozambiqueLicenceTypesHaveARuleSet() throws Exception {
		List<RuleSet> sets = all().stream().filter(rs -> "LNP".equals(rs.appliesTo().product())).toList();
		assertThat(sets).hasSize(29);
		assertThat(sets.stream().map(rs -> rs.appliesTo().serviceCode()).distinct().count()).isEqualTo(29);
		// 114 eligibility lines. Extra rules: ANIMAL_MOVEMENT checks two lines twice (answer + official register),
		// PEST_DEALER adds a form check to two officer lines, VOCATIONAL_ASSESSOR adds the verifier-role check, and
		// nine partial licence checks sit next to their officer lines.
		assertThat(sets.stream().mapToInt(rs -> rs.rules().size()).sum()).isEqualTo(128);
	}

	private static RuleSet byService(String code) throws Exception {
		return all().stream().filter(rs -> code.equals(rs.appliesTo().serviceCode())).findFirst().orElseThrow();
	}

	private static final EligibilityEngine OFFLINE = new EligibilityEngine(
			(c, s, m, d) -> RecordLookup.Answer.UNAVAILABLE, Clock.systemUTC());

	private static final Caller CALLER = new Caller("T", null, null);

	@Test
	void cashewWarehouseScalesAndRecordsAreCheckedFromTheForm() throws Exception {
		RuleSet rs = byService("CASHEW");
		Map<String, Object> ok = Map.of("raisedDryStorage", "YES", "calibratedScales", "YES",
				"traceabilityRecordsKept", "YES");
		var r = OFFLINE.check(rs, ok, Mode.SUBMIT, "en", CALLER);
		assertThat(r.results().stream().filter(x -> x.ruleId().matches("R[123]")))
			.allMatch(x -> x.outcome() == org.egov.eligibility.model.Model.RuleOutcome.PASS);
		var bad = OFFLINE.check(rs, Map.of("raisedDryStorage", "YES", "calibratedScales", "NO",
				"traceabilityRecordsKept", "YES"), Mode.SUBMIT, "pt", CALLER);
		assertThat(bad.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
		assertThat(bad.results().stream().filter(x -> x.ruleId().equals("R2")).findFirst().orElseThrow().reason())
			.contains("calibradas");
	}

	@Test
	void verifierTrainingIsRequiredOnlyForVerifierRoles() throws Exception {
		RuleSet rs = byService("VOCATIONAL_ASSESSOR");
		var assessorOnly = OFFLINE.check(rs, Map.of("assessorCategory", Map.of("selected", List.of("assessor.ict")),
				"assessorTrainingCompleted", "YES"), Mode.SUBMIT, "en", CALLER);
		assertThat(assessorOnly.results().stream().filter(x -> x.ruleId().equals("R3V")).findFirst().orElseThrow()
			.outcome()).isEqualTo(org.egov.eligibility.model.Model.RuleOutcome.NOT_APPLICABLE);
		var verifierNoTraining = OFFLINE.check(rs, Map.of("assessorCategory",
				Map.of("selected", List.of("internalverifier.ict")), "assessorTrainingCompleted", "YES",
				"verifierTrainingCompleted", "NO"), Mode.SUBMIT, "en", CALLER);
		assertThat(verifierNoTraining.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
	}

	private static EligibilityEngine standIn() throws Exception {
		Map<String, Object> raw;
		try (InputStream in = AllRuleSetsTest.class.getResourceAsStream("/standin-registry.json")) {
			raw = JSON.readValue(in, new TypeReference<Map<String, Object>>() {
			});
		}
		Map<String, List<Map<String, Object>>> recs = new java.util.HashMap<>();
		raw.forEach((k, v) -> {
			if (!k.startsWith("_")) {
				@SuppressWarnings("unchecked")
				List<Map<String, Object>> l = (List<Map<String, Object>>) v;
				recs.put(k, l);
			}
		});
		return new EligibilityEngine(new org.egov.eligibility.facts.StandInRecordLookup(recs), Clock.systemUTC());
	}

	@Test
	void higherEducationProgrammeNeedsAValidInstitutionLicence() throws Exception {
		EligibilityEngine e = standIn();
		RuleSet rs = byService("HE_PROGRAMME");
		var ok = e.check(rs, Map.of("institutionLicenceNo", "MZ-HEI-0001"), Mode.SUBMIT, "en", CALLER);
		assertThat(ok.results().stream().filter(x -> x.ruleId().equals("R1")).findFirst().orElseThrow().outcome())
			.isEqualTo(org.egov.eligibility.model.Model.RuleOutcome.PASS);
		var suspended = e.check(rs, Map.of("institutionLicenceNo", "MZ-HEI-0002"), Mode.SUBMIT, "pt", CALLER);
		assertThat(suspended.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
		assertThat(suspended.results().stream().filter(x -> x.ruleId().equals("R1")).findFirst().orElseThrow()
			.reason()).contains("ensino superior");
	}

	@Test
	void fertiliserProductNeedsAValidOperatorLicenceButAnOfficerStillChecksTheRole() throws Exception {
		EligibilityEngine e = standIn();
		RuleSet rs = byService("FERT_PRODUCT");
		var valid = e.check(rs, Map.of("registrantLicenceNumber", "MZ-FO-0001"), Mode.SUBMIT, "en", CALLER);
		var ids = valid.results().stream().map(x -> x.ruleId() + "=" + x.outcome()).toList();
		assertThat(ids).contains("R2=NEEDS_CHECK", "R2A=PASS");
		var expired = e.check(rs, Map.of("registrantLicenceNumber", "MZ-FO-0002"), Mode.SUBMIT, "en", CALLER);
		assertThat(expired.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
	}

	@Test
	void aquacultureChecksAWaterLicenceOnlyWhenOneIsGiven() throws Exception {
		EligibilityEngine e = standIn();
		RuleSet rs = byService("AQUACULTURE");
		var none = e.check(rs, Map.of(), Mode.SUBMIT, "en", CALLER);
		assertThat(none.results().stream().filter(x -> x.ruleId().equals("R2A")).findFirst().orElseThrow().outcome())
			.isEqualTo(org.egov.eligibility.model.Model.RuleOutcome.NOT_APPLICABLE);
		var bad = e.check(rs, Map.of("waterUseLicenceNo", "NOPE"), Mode.SUBMIT, "en", CALLER);
		assertThat(bad.results().stream().filter(x -> x.ruleId().equals("R2A")).findFirst().orElseThrow().outcome())
			.isEqualTo(org.egov.eligibility.model.Model.RuleOutcome.FAIL);
	}

	@Test
	void benefitExampleUsesAgeFromDateOfBirthTheWholeHouseholdAndTheSocialRegistry() throws Exception {
		EligibilityEngine e = standIn();
		RuleSet rs = byService("EXAMPLE_PSSB_IDOSOS");
		assertThat(rs.appliesTo().product()).isEqualTo("STUDIO");
		Map<String, Object> ok = Map.of("applicantDateOfBirth", "1950-03-10", "householdRegistryId", "MZ-HH-0001",
				"householdMembers", List.of(Map.of("ableToWork", false)));
		var r = e.check(rs, ok, Mode.SUBMIT, "en", CALLER);
		assertThat(r.results().stream().map(x -> x.ruleId() + "=" + x.outcome()).toList()).containsExactly(
				"R1_AGE_60_OR_OVER=PASS", "R2_NO_MEMBER_ABLE_TO_WORK=PASS", "R3_VERIFIED_POOR=PASS",
				"R4_COMMUNITY_IDENTIFIED=NEEDS_CHECK");
		var young = e.check(rs, Map.of("applicantDateOfBirth", "1980-01-01", "householdRegistryId", "MZ-HH-0001",
				"householdMembers", List.of()), Mode.PRECHECK, "pt", CALLER);
		assertThat(young.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
		assertThat(young.guidanceOnly()).isTrue();
		var worker = e.check(rs, Map.of("applicantDateOfBirth", "1950-03-10", "householdRegistryId", "MZ-HH-0001",
				"householdMembers", List.of(Map.of("ableToWork", false), Map.of("ableToWork", true))), Mode.SUBMIT,
				"en", CALLER);
		assertThat(worker.results().stream().filter(x -> x.ruleId().startsWith("R2")).findFirst().orElseThrow()
			.outcome()).isEqualTo(org.egov.eligibility.model.Model.RuleOutcome.FAIL);
		var lapsed = e.check(rs, Map.of("applicantDateOfBirth", "1950-03-10", "householdRegistryId", "MZ-HH-0002",
				"householdMembers", List.of()), Mode.SUBMIT, "en", CALLER);
		assertThat(lapsed.results().stream().filter(x -> x.ruleId().startsWith("R3")).findFirst().orElseThrow()
			.outcome()).isEqualTo(org.egov.eligibility.model.Model.RuleOutcome.FAIL);
		// A missing answer names the form's own question and asks for it, not the "not met" next step.
		var noDate = e.check(rs, Map.of("householdRegistryId", "MZ-HH-0001", "householdMembers", List.of()),
				Mode.PRECHECK, "en", CALLER);
		var r1 = noDate.results().get(0);
		assertThat(r1.outcome()).isEqualTo(org.egov.eligibility.model.Model.RuleOutcome.NEEDS_CHECK);
		assertThat(r1.reason()).contains("Applicant's date of birth").doesNotContain("applicantDateOfBirth");
		assertThat(r1.nextStep()).startsWith("Answer the missing question");
	}

	@Test
	void pesticideStoreKeepsTheOfficerCheckForWhatTheFormDoesNotAsk() throws Exception {
		RuleSet rs = byService("PEST_DEALER");
		var r = OFFLINE.check(rs, Map.of("lockedStore", "YES", "storedApartFromFood", "YES",
				"handlingTrainingCompleted", "YES"), Mode.SUBMIT, "en", CALLER);
		var ids = r.results().stream().map(x -> x.ruleId() + "=" + x.outcome()).toList();
		assertThat(ids).contains("R1=NEEDS_CHECK", "R1A=PASS", "R2=NEEDS_CHECK", "R2A=PASS");
	}

	@Test
	void everyRuleSetIsPublishableAgainstItsRealForm() throws Exception {
		for (RuleSet rs : all()) {
			Map<String, Object> schema = form(rs.appliesTo().serviceCode());
			assertThat(schema).as("form for " + rs.appliesTo().serviceCode()).isNotNull();
			var findings = RuleSetValidator.validate(rs, RuleSetValidator.fieldsOf(schema));
			assertThat(RuleSetValidator.hasErrors(findings)).as(rs.code() + " " + findings).isFalse();
			assertThat(findings).as(rs.code()).noneMatch(f -> f.message().contains("is not in the service's form"));
		}
	}

	@Test
	void anEmptyApplicationNeverComesOutEligible() throws Exception {
		EligibilityEngine engine = new EligibilityEngine((c, s, m, d) -> RecordLookup.Answer.UNAVAILABLE,
				Clock.systemUTC());
		for (RuleSet rs : all()) {
			CheckResult r = engine.check(rs, Map.of(), Mode.SUBMIT, "en", new Caller("T", null, null));
			assertThat(r.outcome()).as(rs.code()).isNotEqualTo(Outcome.ELIGIBLE);
		}
	}
}
