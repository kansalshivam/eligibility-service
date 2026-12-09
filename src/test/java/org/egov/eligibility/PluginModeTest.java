package org.egov.eligibility;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The one step setting {@code mode}, how it sits with the older settings, and what a stop answer looks like. */
@SpringBootTest
@AutoConfigureMockMvc
class PluginModeTest {

	@Autowired
	MockMvc mvc;

	/** A cashew trader whose scales are not calibrated: not eligible under the example rules. */
	private static final String NOT_ELIGIBLE = """
			{"context":{"tenantId":"DEMO","serviceCode":"CASHEW","applicationNumber":"APP-1","action":"ACTION_1"},
			 "config":{%s},
			 "application":{"serviceDetails":{"raisedDryStorage":"YES","calibratedScales":"NO","traceabilityRecordsKept":"YES"}%s}}""";

	private ResultActions call(String config, String more) throws Exception {
		return mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON)
			.content(NOT_ELIGIBLE.formatted(config, more)));
	}

	@Test
	void stopModeStopsWithThePlainMessageFirst() throws Exception {
		String body = call("\"mode\":\"STOP\"", "").andExpect(status().is(422))
			.andExpect(jsonPath("$.status").value("FAILURE"))
			.andExpect(jsonPath("$.message").value(containsString("calibrated")))
			.andReturn().getResponse().getContentAsString();
		// A host that shows the raw answer shows the plain line first; no address or code comes before it.
		assertThat(body).startsWith("{\"message\":\"");
		assertThat(body.substring(0, body.indexOf("\",\"status\""))).doesNotContain("ELIGIBILITY_", "http");
	}

	@Test
	void flagModeNeverStopsAndSaysWhichOlderSettingsItDidNotUse() throws Exception {
		call("\"mode\":\"FLAG\",\"onNotEligible\":\"BLOCK\",\"onNeedsCheck\":\"BLOCK\"", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.data.outcome").value("NOT_ELIGIBLE"))
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true))
			.andExpect(jsonPath("$.data.settingsNotes", hasItem(containsString("onNotEligible 'BLOCK' is not used"))))
			.andExpect(jsonPath("$.data.settingsNotes", hasItem(containsString("onNeedsCheck BLOCK is not used"))));
	}

	@Test
	void aMisspeltModeFallsBackToFlagAndSaysSo() throws Exception {
		call("\"mode\":\"STOPP\"", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.data.settingsNotes[0]").value(containsString("mode 'STOPP'")));
	}

	@Test
	void theOlderSettingStillWorksWhenModeIsNotGiven() throws Exception {
		call("\"onNotEligible\":\"BLOCK\"", "").andExpect(status().is(422));
		call("\"onNotEligible\":\"FLAG\"", "").andExpect(status().isOk());
	}

	@Test
	void earlierResultsTheHostSendsBackAreNeverRead() throws Exception {
		// The host keeps every run's record in additionalDetails and sends the application back on each call.
		StringBuilder history = new StringBuilder();
		for (int i = 0; i < 200; i++) {
			history.append(i == 0 ? "" : ",").append("{\"outcome\":\"ELIGIBLE\",\"calibratedScales\":\"YES\"}");
		}
		call("\"mode\":\"STOP\"", ",\"additionalDetails\":{\"pluginResults\":{\"ELIGIBILITY\":[" + history + "]}}")
			.andExpect(status().is(422))
			.andExpect(jsonPath("$.data.outcome").value("NOT_ELIGIBLE"));
	}
}
