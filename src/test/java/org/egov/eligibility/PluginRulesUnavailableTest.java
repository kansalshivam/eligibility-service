package org.egov.eligibility;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** MDMS cannot be reached: flag mode still answers normally ("not checked"), stop mode stops with the reason. */
@SpringBootTest(properties = { "eligibility.store=mdms", "eligibility.mdms.base-url=http://127.0.0.1:1",
		"eligibility.mdms.timeout=500ms" })
@AutoConfigureMockMvc
class PluginRulesUnavailableTest {

	@Autowired
	MockMvc mvc;

	private static final String REQUEST = """
			{"context":{"tenantId":"DEMO","serviceCode":"S","applicationNumber":"A-1","action":"ACTION_1"},
			 "config":{%s},"application":{"serviceDetails":{}}}""";

	@Test
	void rulesThatCannotBeReadNeverStopTheApplicantUnlessTheServiceAsksForIt() throws Exception {
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(REQUEST.formatted("")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.outcome").value("NOT_CHECKED"))
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true))
			.andExpect(jsonPath("$.data.error").value("ELIGIBILITY_RULES_UNAVAILABLE"));
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(REQUEST.formatted("\"mode\":\"STOP\"")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.outcome").value("NOT_CHECKED"))
			.andExpect(jsonPath("$.data.error").value("ELIGIBILITY_RULES_UNAVAILABLE"));
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(REQUEST.formatted("\"mode\":\"STOP\",\"onNotChecked\":\"BLOCK\"")))
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_RULES_UNAVAILABLE"));
	}

	@Test
	void theDirectCheckAnswers503() throws Exception {
		mvc.perform(post("/v1/_check").header("X-Tenant-ID", "DEMO").contentType(MediaType.APPLICATION_JSON)
			.content("{\"serviceCode\":\"S\",\"answers\":{}}"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_RULES_UNAVAILABLE"));
	}
}
