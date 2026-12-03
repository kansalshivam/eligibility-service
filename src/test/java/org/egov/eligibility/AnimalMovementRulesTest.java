package org.egov.eligibility;

import org.egov.eligibility.engine.EligibilityEngine;
import org.egov.eligibility.engine.RuleSetValidator;
import org.egov.eligibility.facts.RecordLookup;
import org.egov.eligibility.facts.RecordLookup.Caller;
import org.egov.eligibility.facts.StandInRecordLookup;
import org.egov.eligibility.model.Model.CheckResult;
import org.egov.eligibility.model.Model.Mode;
import org.egov.eligibility.model.Model.Outcome;
import org.egov.eligibility.model.Model.RuleOutcome;
import org.egov.eligibility.model.Model.RuleResult;
import org.egov.eligibility.model.Model.RuleSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real rule set written from the Mozambique live animal movement licence's four eligibility lines, checked
 * against the stand-in registry. Every case a citizen or officer can meet is here.
 */
class AnimalMovementRulesTest {

	private static final ObjectMapper JSON = JsonMapper.builder().build();

	private static final Caller CALLER = new Caller("SKMZ1", "test-user", null);

	private RuleSet rules;

	private EligibilityEngine engine;

	@BeforeEach
	void setUp() throws Exception {
		try (InputStream in = getClass().getResourceAsStream("/rulesets/ANIMAL_MOVEMENT.json")) {
			rules = JSON.readValue(in, RuleSet.class);
		}
		Map<String, Object> raw;
		try (InputStream in = getClass().getResourceAsStream("/standin-registry.json")) {
			raw = JSON.readValue(in, new TypeReference<Map<String, Object>>() {
			});
		}
		Map<String, List<Map<String, Object>>> records = new HashMap<>();
		raw.forEach((k, v) -> {
			if (!k.startsWith("_")) {
				@SuppressWarnings("unchecked")
				List<Map<String, Object>> list = (List<Map<String, Object>>) v;
				records.put(k, list);
			}
		});
		engine = new EligibilityEngine(new StandInRecordLookup(records),
				Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"), ZoneOffset.UTC));
	}

	/** A complete, eligible application: own transport, breeding, not from a restricted area. */
	private static Map<String, Object> goodBreeding() {
		Map<String, Object> a = new HashMap<>();
		a.put("movementCategory", Map.of("selected", List.of("breeding.cattle")));
		a.put("originDistrict", "TEST_DISTRICT_OK");
		a.put("fromRestrictedZone", "NO");
		a.put("movementDate", "2026-12-05");
		a.put("transporterType", "OWN_TRANSPORT");
		a.put("destinationPremisesType", "LIVESTOCK_HOLDING");
		return a;
	}

	private static Map<String, RuleOutcome> byRule(CheckResult r) {
		return r.results().stream().collect(Collectors.toMap(RuleResult::ruleId, RuleResult::outcome));
	}

	@Test
	void ruleSetIsPublishableAgainstTheRealForm() throws Exception {
		Map<String, Object> form;
		try (InputStream in = getClass().getResourceAsStream("/forms/ANIMAL_MOVEMENT.form-schema.json")) {
			form = JSON.readValue(in, new TypeReference<Map<String, Object>>() {
			});
		}
		@SuppressWarnings("unchecked")
		Map<String, Object> schema = form.containsKey("schema") ? (Map<String, Object>) form.get("schema") : form;
		var findings = RuleSetValidator.validate(rules, RuleSetValidator.fieldsOf(schema));
		assertThat(RuleSetValidator.hasErrors(findings)).as(findings.toString()).isFalse();
		assertThat(findings).noneMatch(f -> f.message().contains("is not in the service's form"));
	}

	@Test
	void breedingWithOwnTransportNeedsOnlyTheOfficersOwnershipCheck() {
		CheckResult r = engine.check(rules, goodBreeding(), Mode.SUBMIT, "en", CALLER);
		Map<String, RuleOutcome> o = byRule(r);
		assertThat(o.get("R1_OWNER_OR_AUTHORITY")).isEqualTo(RuleOutcome.NEEDS_CHECK);
		assertThat(o.get("R2_NOT_RESTRICTED_DECLARED")).isEqualTo(RuleOutcome.PASS);
		assertThat(o.get("R2B_NOT_ON_RESTRICTED_LIST")).isEqualTo(RuleOutcome.PASS);
		assertThat(o.get("R3_SLAUGHTER_DESTINATION_TYPE")).isEqualTo(RuleOutcome.NOT_APPLICABLE);
		assertThat(o.get("R3B_SLAUGHTERHOUSE_REGISTERED")).isEqualTo(RuleOutcome.NOT_APPLICABLE);
		assertThat(o.get("R4_TRANSPORTER_REGISTERED")).isEqualTo(RuleOutcome.NOT_APPLICABLE);
		// The ownership line can never be checked by a system, so the overall answer is "an officer checks".
		assertThat(r.outcome()).isEqualTo(Outcome.NEEDS_CHECK);
		assertThat(r.guidanceOnly()).isFalse();
	}

	@Test
	void declaredRestrictedAreaIsNotEligibleWithAReasonAndNextStep() {
		Map<String, Object> a = goodBreeding();
		a.put("fromRestrictedZone", "YES");
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		assertThat(r.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
		RuleResult r2 = r.results().stream().filter(x -> x.ruleId().equals("R2_NOT_RESTRICTED_DECLARED")).findFirst()
			.orElseThrow();
		assertThat(r2.reason()).contains("movement restriction");
		assertThat(r2.nextStep()).contains("district veterinary office");
	}

	@Test
	void officialRestrictedListCatchesWhatTheApplicantDidNotDeclare() {
		Map<String, Object> a = goodBreeding();
		a.put("originDistrict", "TEST_DISTRICT_RESTRICTED");
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		assertThat(byRule(r).get("R2_NOT_RESTRICTED_DECLARED")).isEqualTo(RuleOutcome.PASS);
		assertThat(byRule(r).get("R2B_NOT_ON_RESTRICTED_LIST")).isEqualTo(RuleOutcome.FAIL);
		assertThat(r.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
	}

	@Test
	void restrictionOnlyCountsOnTheMovementDate() {
		Map<String, Object> a = goodBreeding();
		a.put("originDistrict", "TEST_DISTRICT_RESTRICTED");
		a.put("movementDate", "2027-02-15"); // after the stand-in restriction ends
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		assertThat(byRule(r).get("R2B_NOT_ON_RESTRICTED_LIST")).isEqualTo(RuleOutcome.PASS);
	}

	@Test
	void slaughterToARegisteredSlaughterhousePasses() {
		Map<String, Object> a = goodBreeding();
		a.put("movementCategory", Map.of("selected", List.of("slaughter.cattle")));
		a.put("destinationPremisesType", "SLAUGHTERHOUSE");
		a.put("destinationEstablishmentRegNo", "MZ-SH-0001");
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		assertThat(byRule(r).get("R3_SLAUGHTER_DESTINATION_TYPE")).isEqualTo(RuleOutcome.PASS);
		assertThat(byRule(r).get("R3B_SLAUGHTERHOUSE_REGISTERED")).isEqualTo(RuleOutcome.PASS);
	}

	@Test
	void slaughterToAFarmFails() {
		Map<String, Object> a = goodBreeding();
		a.put("movementCategory", Map.of("selected", List.of("slaughter.pigs")));
		a.put("destinationPremisesType", "LIVESTOCK_HOLDING");
		a.put("destinationEstablishmentRegNo", "MZ-SH-0001");
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		assertThat(byRule(r).get("R3_SLAUGHTER_DESTINATION_TYPE")).isEqualTo(RuleOutcome.FAIL);
		assertThat(r.outcome()).isEqualTo(Outcome.NOT_ELIGIBLE);
	}

	@Test
	void slaughterhouseWhoseRegistrationEndedBeforeTheMovementFails() {
		Map<String, Object> a = goodBreeding();
		a.put("movementCategory", Map.of("selected", List.of("slaughter.cattle")));
		a.put("destinationPremisesType", "SLAUGHTERHOUSE");
		a.put("destinationEstablishmentRegNo", "MZ-SH-0002");
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		assertThat(byRule(r).get("R3B_SLAUGHTERHOUSE_REGISTERED")).isEqualTo(RuleOutcome.FAIL);
	}

	@Test
	void commercialTransporterMustBeRegisteredAndActive() {
		Map<String, Object> a = goodBreeding();
		a.put("transporterType", "COMMERCIAL_TRANSPORTER");
		a.put("transporterRegNo", "MZ-TR-0001");
		assertThat(byRule(engine.check(rules, a, Mode.SUBMIT, "en", CALLER)).get("R4_TRANSPORTER_REGISTERED"))
			.isEqualTo(RuleOutcome.PASS);
		a.put("transporterRegNo", "MZ-TR-0002"); // record marked inactive
		assertThat(byRule(engine.check(rules, a, Mode.SUBMIT, "en", CALLER)).get("R4_TRANSPORTER_REGISTERED"))
			.isEqualTo(RuleOutcome.FAIL);
		a.put("transporterRegNo", "UNKNOWN-123");
		assertThat(byRule(engine.check(rules, a, Mode.SUBMIT, "en", CALLER)).get("R4_TRANSPORTER_REGISTERED"))
			.isEqualTo(RuleOutcome.FAIL);
	}

	@Test
	void missingRegistrationNumberNeedsAPersonNotARefusal() {
		Map<String, Object> a = goodBreeding();
		a.put("transporterType", "COMMERCIAL_TRANSPORTER");
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		RuleResult r4 = r.results().stream().filter(x -> x.ruleId().equals("R4_TRANSPORTER_REGISTERED")).findFirst()
			.orElseThrow();
		assertThat(r4.outcome()).isEqualTo(RuleOutcome.NEEDS_CHECK);
		assertThat(r4.reason()).contains("Transporter registration No.").doesNotContain("transporterRegNo");
		assertThat(r4.nextStep()).startsWith("Answer the missing question");
		assertThat(r.outcome()).isEqualTo(Outcome.NEEDS_CHECK);
	}

	@Test
	void registryDownNeverBlocksOrPasses() {
		RecordLookup down = (caller, schema, match, activeOn) -> RecordLookup.Answer.UNAVAILABLE;
		EligibilityEngine e = new EligibilityEngine(down, Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"),
				ZoneOffset.UTC));
		Map<String, Object> a = goodBreeding();
		a.put("transporterType", "COMMERCIAL_TRANSPORTER");
		a.put("transporterRegNo", "MZ-TR-0001");
		CheckResult r = e.check(rules, a, Mode.SUBMIT, "en", CALLER);
		assertThat(byRule(r).get("R4_TRANSPORTER_REGISTERED")).isEqualTo(RuleOutcome.NEEDS_CHECK);
		assertThat(byRule(r).get("R2B_NOT_ON_RESTRICTED_LIST")).isEqualTo(RuleOutcome.NEEDS_CHECK);
		assertThat(r.outcome()).isEqualTo(Outcome.NEEDS_CHECK);
	}

	@Test
	void precheckIsGuidanceOnlyAndPortugueseWorks() {
		CheckResult r = engine.check(rules, goodBreeding(), Mode.PRECHECK, "pt_MZ", CALLER);
		assertThat(r.guidanceOnly()).isTrue();
		assertThat(r.summary()).contains("apenas orientação");
		assertThat(r.results().getFirst().label()).startsWith("O titular");
		assertThat(r.results().getFirst().reason()).isEqualTo("Um funcionário verifica isto.");
		CheckResult en = engine.check(rules, goodBreeding(), Mode.PRECHECK, "en", CALLER);
		assertThat(en.summary()).contains("guidance only");
	}

	@Test
	void factsUsedNeverEchoValues() {
		Map<String, Object> a = goodBreeding();
		a.put("transporterType", "COMMERCIAL_TRANSPORTER");
		a.put("transporterRegNo", "MZ-TR-0001");
		CheckResult r = engine.check(rules, a, Mode.SUBMIT, "en", CALLER);
		String all = r.toString();
		assertThat(all).doesNotContain("MZ-TR-0001").doesNotContain("TEST_DISTRICT_OK");
	}
}
