package org.egov.eligibility;

import org.egov.eligibility.engine.EligibilityEngine;
import org.egov.eligibility.engine.RuleSetValidator;
import org.egov.eligibility.client.RecordLookup;
import org.egov.eligibility.client.RecordLookup.Caller;
import org.egov.eligibility.dto.Model.CheckResult;
import org.egov.eligibility.dto.Model.Mode;
import org.egov.eligibility.dto.Model.Outcome;
import org.egov.eligibility.dto.Model.RuleSet;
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
class ExampleRuleSetsTest {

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
		try (InputStream in = ExampleRuleSetsTest.class.getResourceAsStream("/forms/" + serviceCode + ".form-schema.json")) {
			if (in == null) {
				return null;
			}
			Map<String, Object> f = JSON.readValue(in, new TypeReference<Map<String, Object>>() {
			});
			return f.containsKey("schema") ? (Map<String, Object>) f.get("schema") : f;
		}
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
			.allMatch(x -> x.outcome() == org.egov.eligibility.dto.Model.RuleOutcome.PASS);
		var bad = OFFLINE.check(rs, Map.of("raisedDryStorage", "YES", "calibratedScales", "NO",
				"traceabilityRecordsKept", "YES"), Mode.SUBMIT, "pt", CALLER);
		assertThat(bad.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
		assertThat(bad.results().stream().filter(x -> x.ruleId().equals("R2")).findFirst().orElseThrow().reason())
			.contains("calibradas");
	}

	private static EligibilityEngine standIn() throws Exception {
		Map<String, Object> raw;
		try (InputStream in = ExampleRuleSetsTest.class.getResourceAsStream("/standin-registry.json")) {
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
		return new EligibilityEngine(new org.egov.eligibility.client.StandInRecordLookup(recs), Clock.systemUTC());
	}

	@Test
	void higherEducationProgrammeNeedsAValidInstitutionLicence() throws Exception {
		EligibilityEngine e = standIn();
		RuleSet rs = byService("HE_PROGRAMME");
		var ok = e.check(rs, Map.of("institutionLicenceNo", "MZ-HEI-0001"), Mode.SUBMIT, "en", CALLER);
		assertThat(ok.results().stream().filter(x -> x.ruleId().equals("R1")).findFirst().orElseThrow().outcome())
			.isEqualTo(org.egov.eligibility.dto.Model.RuleOutcome.PASS);
		var suspended = e.check(rs, Map.of("institutionLicenceNo", "MZ-HEI-0002"), Mode.SUBMIT, "pt", CALLER);
		assertThat(suspended.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
		assertThat(suspended.results().stream().filter(x -> x.ruleId().equals("R1")).findFirst().orElseThrow()
			.reason()).contains("ensino superior");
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
			.outcome()).isEqualTo(org.egov.eligibility.dto.Model.RuleOutcome.FAIL);
		var lapsed = e.check(rs, Map.of("applicantDateOfBirth", "1950-03-10", "householdRegistryId", "MZ-HH-0002",
				"householdMembers", List.of()), Mode.SUBMIT, "en", CALLER);
		assertThat(lapsed.results().stream().filter(x -> x.ruleId().startsWith("R3")).findFirst().orElseThrow()
			.outcome()).isEqualTo(org.egov.eligibility.dto.Model.RuleOutcome.FAIL);
		// A missing answer names the form's own question and asks for it, not the "not met" next step.
		var noDate = e.check(rs, Map.of("householdRegistryId", "MZ-HH-0001", "householdMembers", List.of()),
				Mode.PRECHECK, "en", CALLER);
		var r1 = noDate.results().get(0);
		assertThat(r1.outcome()).isEqualTo(org.egov.eligibility.dto.Model.RuleOutcome.NEEDS_CHECK);
		assertThat(r1.reason()).contains("Applicant's date of birth").doesNotContain("applicantDateOfBirth");
		assertThat(r1.nextStep()).startsWith("Answer the missing question");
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
