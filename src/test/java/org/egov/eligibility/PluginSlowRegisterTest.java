package org.egov.eligibility;

import java.time.LocalDate;
import java.util.Map;

import org.egov.eligibility.client.RecordLookup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Through the plug-in endpoint, with a register that hangs: the block still answers quickly (inside the host's own time
 * limit), in flag mode as a normal answer, and the rules it could not check go to the officer.
 */
@SpringBootTest(properties = "eligibility.registry.lookup-budget=300ms")
@AutoConfigureMockMvc
class PluginSlowRegisterTest {

	@TestConfiguration
	static class HangingRegister {

		@Bean
		@Primary
		RecordLookup hanging() {
			return (RecordLookup.Caller c, String s, Map<String, Object> m, LocalDate d) -> {
				try {
					Thread.sleep(10_000);
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				return RecordLookup.Answer.UNAVAILABLE;
			};
		}
	}

	@Autowired
	MockMvc mvc;

	@Test
	void aHangingRegisterStillGetsAFastFlaggedAnswer() throws Exception {
		String req = """
				{"context":{"tenantId":"DEMO","serviceCode":"ANIMAL_MOVEMENT","applicationNumber":"A-9","action":"ACTION_1"},
				 "config":{"locale":"en"},
				 "application":{"serviceDetails":{"movementCategory":{"selected":["slaughter.cattle"]},"originDistrict":"D1",
				   "fromRestrictedZone":"NO","movementDate":"2099-01-10","transporterType":"COMMERCIAL_TRANSPORTER",
				   "transporterRegNo":"MZ-TR-0001","destinationPremisesType":"SLAUGHTERHOUSE","destinationEstablishmentRegNo":"MZ-SH-0001"}}}""";
		long start = System.nanoTime();
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.outcome").value("NEEDS_CHECK"))
			.andExpect(jsonPath("$.data.flaggedForOfficer").value(true));
		long tookMs = (System.nanoTime() - start) / 1_000_000;
		// Three register look-ups that would each hang for 10 s; the whole answer comes back in about the budget.
		assertThat(tookMs).isLessThan(2000);
	}
}
