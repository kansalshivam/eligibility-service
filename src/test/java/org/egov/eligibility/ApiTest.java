package org.egov.eligibility;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The HTTP API end to end, with file rule sets and the stand-in registry. */
@SpringBootTest
@AutoConfigureMockMvc
class ApiTest {

	@Autowired
	MockMvc mvc;

	private static final String SLAUGHTER_OK = """
			{"serviceCode":"ANIMAL_MOVEMENT","mode":"SUBMIT","locale":"en","answers":{
			 "movementCategory":{"selected":["slaughter.cattle"]},"originDistrict":"D1","fromRestrictedZone":"NO",
			 "movementDate":"2099-01-10","transporterType":"OWN_TRANSPORT",
			 "destinationPremisesType":"SLAUGHTERHOUSE","destinationEstablishmentRegNo":"MZ-SH-0001"}}""";

	@Test
	void checkByServiceCode() throws Exception {
		mvc.perform(post("/v1/_check").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON)
			.content(SLAUGHTER_OK))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.outcome").value("NEEDS_CHECK"))
			.andExpect(jsonPath("$.ruleSet.code").value("MZ_ANIMAL_MOVEMENT_ELIGIBILITY"))
			.andExpect(jsonPath("$.results[?(@.ruleId=='R3B_SLAUGHTERHOUSE_REGISTERED')].outcome").value(hasItem("PASS")))
			.andExpect(jsonPath("$.guidanceOnly").value(false));
	}

	@Test
	void unknownServiceIs404InDigitErrorShape() throws Exception {
		mvc.perform(post("/v1/_check").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON)
			.content("{\"serviceCode\":\"NO_SUCH\",\"answers\":{}}"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_RULESET_NOT_FOUND"));
	}

	@Test
	void tenantHeaderIsRequired() throws Exception {
		mvc.perform(post("/v1/_check").contentType(MediaType.APPLICATION_JSON).content(SLAUGHTER_OK))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_HEADER_MISSING"));
	}

	@Test
	void listAndGetRuleSets() throws Exception {
		mvc.perform(get("/v1/rulesets").header("X-Tenant-ID", "DEMO").param("serviceCode", "ANIMAL_MOVEMENT"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].code").value("MZ_ANIMAL_MOVEMENT_ELIGIBILITY"));
		mvc.perform(get("/v1/rulesets/MZ_ANIMAL_MOVEMENT_ELIGIBILITY").header("X-Tenant-ID", "DEMO"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rules.length()").value(6));
	}

	@Test
	void validateFindsAnUnknownOperatorAndAMissingReason() throws Exception {
		String bad = """
				{"ruleSet":{"code":"X","appliesTo":{"serviceCode":"S"},"rules":[
				 {"id":"A","kind":"ANSWER","label":{"text":{"en":"Age"}},"check":{"field":"age","op":"olderThan","value":18}}
				]}}""";
		mvc.perform(post("/v1/rulesets/_validate").contentType(MediaType.APPLICATION_JSON).content(bad))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.publishable").value(false))
			.andExpect(jsonPath("$.findings[*].message").value(hasItem(containsString("unknown operator"))))
			.andExpect(jsonPath("$.findings[*].message").value(hasItem(containsString("failReason"))));
	}

	@Test
	void studioPluginSucceedsWhenOnlyAnOfficerCheckIsOpen() throws Exception {
		String req = """
				{"requestInfo":{"userInfo":{"uuid":"u-1"}},
				 "context":{"tenantId":"DEMO","serviceCode":"ANIMAL_MOVEMENT","applicationNumber":"APP-1",
				  "currentState":"INITIATED","action":"SUBMIT","triggeredBy":"ON_ACTION"},
				 "config":{"locale":"en"},
				 "application":{"serviceDetails":{"movementCategory":{"selected":["breeding.cattle"]},
				  "originDistrict":"D1","fromRestrictedZone":"NO","movementDate":"2099-01-10","transporterType":"OWN_TRANSPORT"}}}""";
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SUCCESS"))
			.andExpect(jsonPath("$.data.operation").value("ELIGIBILITY"))
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true))
			.andExpect(jsonPath("$.data.reasons[0]").value(containsString("written authority")))
			.andExpect(jsonPath("$.data.eligibility.ruleSet.version").exists())
			.andExpect(jsonPath("$.reasons[0]").value(containsString("written authority")));
	}

	@Test
	void studioPluginBlocksANotEligibleApplicationWithTheReasonWhenSetToBlock() throws Exception {
		String req = """
				{"context":{"tenantId":"DEMO","serviceCode":"ANIMAL_MOVEMENT","action":"SUBMIT","triggeredBy":"ON_ACTION"},
				 "config":{"locale":"pt","onNotEligible":"BLOCK"},
				 "application":{"serviceDetails":{"movementCategory":{"selected":["breeding.cattle"]},
				  "originDistrict":"D1","fromRestrictedZone":"YES","movementDate":"2099-01-10","transporterType":"OWN_TRANSPORT"}}}""";
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.status").value("FAILURE"))
			.andExpect(jsonPath("$.data.reasons[*]").value(hasItem(containsString("restrição"))))
			.andExpect(jsonPath("$.message").value(containsString("restrição")))
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_NOT_ELIGIBLE"));
	}

	@Test
	void studioPluginCanBlockOnOpenChecksWhenConfigured() throws Exception {
		String req = """
				{"context":{"tenantId":"DEMO","serviceCode":"ANIMAL_MOVEMENT","action":"SUBMIT"},
				 "config":{"onNeedsCheck":"BLOCK"},
				 "application":{"serviceDetails":{"movementCategory":{"selected":["breeding.cattle"]},
				  "originDistrict":"D1","fromRestrictedZone":"NO","movementDate":"2099-01-10","transporterType":"OWN_TRANSPORT"}}}""";
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.status").value("FAILURE"))
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_NEEDS_CHECK"));
	}

	@Test
	void studioPluginWithoutRulesSaysNotCheckedAndStopsOnlyWhenTheServiceAsksForIt() throws Exception {
		// Flag mode: a normal answer marked NOT_CHECKED, so the officer sees "not checked" and the host keeps a record
		// (a failed optional step would only be logged and leave nothing).
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content("{\"context\":{\"tenantId\":\"DEMO\",\"serviceCode\":\"NONE\",\"applicationNumber\":\"A-1\",\"action\":\"ACTION_1\"},\"application\":{}}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SUCCESS"))
			.andExpect(jsonPath("$.data.outcome").value("NOT_CHECKED"))
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true))
			.andExpect(jsonPath("$.data.applicationNumber").value("A-1"))
			.andExpect(jsonPath("$.data.reasons[0]").value(containsString("No eligibility rules")));
		// Stop mode (both forms of the setting): a set-up mistake is not the applicant's fault, so by default the action
		// goes on as "not checked" for the officer.
		for (String stop : new String[] { "\"mode\":\"STOP\"", "\"onNotEligible\":\"BLOCK\"" }) {
			mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
				.content("{\"context\":{\"tenantId\":\"DEMO\",\"serviceCode\":\"NONE\"},\"config\":{" + stop + "},\"application\":{}}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("SUCCESS"))
				.andExpect(jsonPath("$.data.outcome").value("NOT_CHECKED"))
				.andExpect(jsonPath("$.data.flaggedForOfficer").value(true));
		}
		// Only onNotChecked BLOCK stops it, with the reason.
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content("{\"context\":{\"tenantId\":\"DEMO\",\"serviceCode\":\"NONE\"},\"config\":{\"mode\":\"STOP\",\"onNotChecked\":\"BLOCK\"},\"application\":{}}"))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.status").value("FAILURE"))
			.andExpect(jsonPath("$.reasons[0]").value(containsString("No eligibility rules")));
	}

	@Test
	void studioPluginAnswerIsACompleteRecordOfTheRun() throws Exception {
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted("").replace("\"action\":\"SUBMIT\"", "\"action\":\"ACTION_1\",\"applicationNumber\":\"APP-7\"")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.applicationNumber").value("APP-7"))
			.andExpect(jsonPath("$.data.action").value("ACTION_1"))
			.andExpect(jsonPath("$.data.outcome").value("NOT_ELIGIBLE"))
			.andExpect(jsonPath("$.data.checkedAt").exists())
			.andExpect(jsonPath("$.data.ruleSet.code").value("MZ_ANIMAL_MOVEMENT_ELIGIBILITY"))
			.andExpect(jsonPath("$.data.ruleSet.version").value(1))
			.andExpect(jsonPath("$.data.blockVersion").exists())
			.andExpect(jsonPath("$.data.reasons").isNotEmpty());
	}

	@Test
	void validateCanTreatAFieldMissingFromTheFormAsAnErrorAtServicePublish() throws Exception {
		String body = """
				{"ruleSet":{"code":"X","appliesTo":{"product":"STUDIO","serviceCode":"S"},"rules":[
				 {"id":"A","kind":"ANSWER","label":{"text":{"en":"18 or older"}},"source":{"text":{"en":"s"}},
				  "check":{"field":"dateOfBirth","fn":"ageYears","op":"greaterThanOrEqual","value":18},
				  "failReason":{"text":{"en":"Under 18."}},"nextStep":{"text":{"en":"Ask."}}}]},
				 "formSchema":{"properties":{"birthDate":{"type":"string"}}}%s}""";
		// While writing rules: a warning only.
		mvc.perform(post("/v1/rulesets/_validate").contentType(MediaType.APPLICATION_JSON).content(body.formatted("")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.publishable").value(true))
			.andExpect(jsonPath("$.findings[0].severity").value("WARNING"));
		// At service (re)publish, after the field was renamed: an error that stops the publish.
		mvc.perform(post("/v1/rulesets/_validate").contentType(MediaType.APPLICATION_JSON).content(body.formatted(",\"formMustMatch\":true")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.publishable").value(false))
			.andExpect(jsonPath("$.findings[0].severity").value("ERROR"))
			.andExpect(jsonPath("$.findings[0].message").value(containsString("renamed or removed")));
	}

	private static final String NOT_ELIGIBLE_MOVEMENT = """
			{"context":{"tenantId":"DEMO","serviceCode":"ANIMAL_MOVEMENT","action":"SUBMIT"},
			 "config":{"locale":"en"%s},
			 "application":{"serviceDetails":{"movementCategory":{"selected":["breeding.cattle"]},
			  "originDistrict":"D1","fromRestrictedZone":"YES","movementDate":"2099-01-10","transporterType":"OWN_TRANSPORT"}}}""";

	@Test
	void studioPluginCanAnswerABlockTheContractWay() throws Exception {
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted(",\"onNotEligible\":\"BLOCK\",\"blockAs\":\"STATUS\"")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("FAILURE"))
			.andExpect(jsonPath("$.data.reasons.length()").value(2))
			// The message leads with what blocked (the restricted area), not the officer's open check.
			.andExpect(jsonPath("$.message").value(containsString("restriction")))
			.andExpect(jsonPath("$.message").value(not(containsString("An officer checks"))))
			.andExpect(jsonPath("$.message").value(not(containsString(".;"))));
	}

	@Test
	void studioPluginFlagsANotEligibleApplicationForTheOfficerByDefault() throws Exception {
		// Agreed first use: check after submit, flag for the officer, refuse nothing. No setting needed for that.
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted("")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SUCCESS"))
			.andExpect(jsonPath("$.data.outcome").value("NOT_ELIGIBLE"))
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true))
			.andExpect(jsonPath("$.data.action").value("SUBMIT"))
			.andExpect(jsonPath("$.data.reasons").isNotEmpty());
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted(",\"onNotEligible\":\"FLAG\"")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true));
	}

	@Test
	void studioPluginWorksAtALaterStepToo() throws Exception {
		// The designer may place the check on any action, not only submit.
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted("").replace("\"action\":\"SUBMIT\"", "\"action\":\"FORWARD_TO_VERIFIER\"")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.action").value("FORWARD_TO_VERIFIER"))
			.andExpect(jsonPath("$.data.outcome").value("NOT_ELIGIBLE"));
	}

	@Test
	void studioPluginUsesThePinnedRuleSetVersion() throws Exception {
		String req = NOT_ELIGIBLE_MOVEMENT.formatted(",\"ruleSetCode\":\"MZ_ANIMAL_MOVEMENT_ELIGIBILITY\",\"ruleSetVersion\":1");
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.eligibility.ruleSet.version").value(1));
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(req.replace("\"ruleSetVersion\":1", "\"ruleSetVersion\":99")))
			// A pinned version that does not exist is never replaced by another version: not checked, with the reason.
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.outcome").value("NOT_CHECKED"))
			.andExpect(jsonPath("$.data.error").value("ELIGIBILITY_RULESET_NOT_FOUND"));
	}

	@Test
	void studioPluginNeverUsesNamePhoneOrEmail() throws Exception {
		// A rule set that tried to read a phone number would be refused at validation; here the answers arrive anyway
		// and are dropped before any rule runs, so nothing about them reaches the result.
		String req = """
				{"context":{"tenantId":"DEMO","serviceCode":"EXAMPLE_PSSB_IDOSOS","action":"SUBMIT"},
				 "config":{"locale":"en"},
				 "application":{"serviceDetails":{"mobileNumber":"+258840000000","owner":{"email":"a@b.c","name":"X"}},
				  "applicants":[{"name":"X","mobileNumber":"+258840000000"}]},
				 "inputs":{"applicantDateOfBirth":"1950-05-01","Phone_Number":"1"}}""";
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().isOk())
			.andExpect(content().string(not(containsString("+258840000000"))))
			.andExpect(content().string(not(containsString("a@b.c"))))
			.andExpect(content().string(not(containsString("mobileNumber"))));
	}

	@Test
	void studioPluginReadsAnswersStudioPassesInExplicitly() throws Exception {
		// Studio strips applicant details; the date of birth the age rule needs arrives in "inputs".
		String req = """
				{"context":{"tenantId":"DEMO","serviceCode":"EXAMPLE_PSSB_IDOSOS","action":"SUBMIT"},
				 "config":{"locale":"en","onNotEligible":"FLAG"},
				 "application":{"serviceDetails":{}},
				 "inputs":{"applicantDateOfBirth":"2001-05-01"}}""";
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.eligibility.results[?(@.ruleId=='R1_AGE_60_OR_OVER')].outcome")
				.value(hasItem("FAIL")));
	}

	@Test
	void fieldsListsWhatTheRulesReadAndMarksPersonalOnes() throws Exception {
		mvc.perform(get("/v1/rulesets/EXAMPLE_PSSB_IDOSOS_ELIGIBILITY/_fields").header("X-Tenant-ID", "DEMO"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.fields[?(@.field=='applicantDateOfBirth')].personal").value(hasItem(true)))
			.andExpect(jsonPath("$.fields[?(@.field=='householdMembers')].usedBy[0]").value(hasItem("R2_NO_MEMBER_ABLE_TO_WORK")))
			.andExpect(jsonPath("$.fields[?(@.field=='householdRegistryId')].personal").value(hasItem(true)))
			.andExpect(jsonPath("$.fields.length()").value(3));
	}

	@Test
	void tryRunsADraftAsGuidanceOnlyAndRefusesADraftWithErrors() throws Exception {
		String draft = """
				{"ruleSet":{"code":"DRAFT","appliesTo":{"product":"STUDIO","serviceCode":"S"},"rules":[
				 {"id":"A","kind":"ANSWER","label":{"text":{"en":"18 or older"}},
				  "check":{"field":"dob","fn":"ageYears","op":"greaterThanOrEqual","value":18},
				  "failReason":{"text":{"en":"Under 18."}},"nextStep":{"text":{"en":"Ask a guardian."}}}]},
				 "answers":{"dob":"2015-01-01"},"locale":"en"}""";
		mvc.perform(post("/v1/rulesets/_try").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON)
			.content(draft))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.outcome").value("NOT_ELIGIBLE"))
			.andExpect(jsonPath("$.mode").value("PRECHECK"))
			.andExpect(jsonPath("$.guidanceOnly").value(true));
		mvc.perform(post("/v1/rulesets/_try").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON)
			.content(draft.replace("ageYears", "ageInMonths")))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_RULESET_INVALID"));
	}

	@Test
	void publishingIsRefusedWhenNoFolderIsSet() throws Exception {
		mvc.perform(post("/v1/rulesets/_publish").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"ruleSet":{"code":"X","appliesTo":{"product":"STUDIO","serviceCode":"S"},"rules":[
					 {"id":"P","kind":"PERSON","label":{"text":{"en":"Officer checks"}},"source":{"text":{"en":"s"}}}]}}"""))
			.andExpect(status().is(409))
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_PUBLISH_OFF"));
	}

	@Test
	void studioPluginChecksItsOwnSettingsBecauseTheHostDoesNot() throws Exception {
		// An unreadable pinned version never quietly becomes "the newest rules".
		for (String v : new String[] {"\"two\"", "\"2.5\"", "0", "-1", "99999999999", "\"99999999999.0\""}) {
			mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
				.content(NOT_ELIGIBLE_MOVEMENT.formatted(",\"ruleSetCode\":\"MZ_ANIMAL_MOVEMENT_ELIGIBILITY\",\"ruleSetVersion\":" + v)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.outcome").value("NOT_CHECKED"))
				.andExpect(jsonPath("$.data.error").value("ELIGIBILITY_SETTINGS_INVALID"));
		}
		// "1", 1 and "1.0" are the same pinned version.
		for (String v : new String[] {"\"1\"", "1", "\"1.0\""}) {
			mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
				.content(NOT_ELIGIBLE_MOVEMENT.formatted(",\"ruleSetCode\":\"MZ_ANIMAL_MOVEMENT_ELIGIBILITY\",\"ruleSetVersion\":" + v)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.ruleSet.version").value(1));
		}
		// A misspelt mode falls back to the safe choice (flag) and says so.
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted(",\"onNotEligible\":\"BLOK\",\"onNeedsCheck\":\"stop\"")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true))
			.andExpect(jsonPath("$.data.settingsNotes[0]").value(containsString("onNotEligible 'BLOK'")))
			.andExpect(jsonPath("$.data.settingsNotes[1]").value(containsString("onNeedsCheck 'stop'")));
		// Lower case is accepted as the same value.
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted(",\"onNotEligible\":\"block\"")))
			.andExpect(status().is(422));
	}

	@Test
	void aPinnedVersionCountsWhenOnlyTheServiceIsGiven() throws Exception {
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE_MOVEMENT.formatted(",\"ruleSetVersion\":99")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.outcome").value("NOT_CHECKED"));
		mvc.perform(post("/v1/_check").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON)
			.content("{\"serviceCode\":\"CASHEW\",\"ruleSetVersion\":99,\"answers\":{}}"))
			.andExpect(status().isNotFound());
	}

	@Test
	void everyErrorHasTheDigitShape() throws Exception {
		mvc.perform(get("/v1/rulesets/X").param("version", "abc").header("X-Tenant-ID", "DEMO"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_BAD_REQUEST"));
		mvc.perform(post("/v1/_check").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON).content("{"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_BAD_REQUEST"));
		mvc.perform(post("/v1/_check").header("X-Tenant-ID", "DEMO").contentType(MediaType.TEXT_PLAIN).content("x"))
			.andExpect(status().isUnsupportedMediaType())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_BAD_REQUEST"));
		mvc.perform(get("/v1/_check"))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_METHOD_NOT_ALLOWED"));
		mvc.perform(get("/nothing-here"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_NOT_FOUND"));
	}

	@Test
	void healthIsUp() throws Exception {
		mvc.perform(get("/actuator/health")).andExpect(status().isOk());
	}
}
