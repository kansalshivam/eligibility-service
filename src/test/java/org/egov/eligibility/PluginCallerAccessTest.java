package org.egov.eligibility;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.egov.eligibility.facts.RecordLookup;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End to end through the plug-in endpoint, with the request shaped the way Studio's public-service sends it (token and
 * user details inside {@code requestInfo}, no Authorization header): the register look-up must receive the caller's
 * token and the user's id, and nothing else from {@code requestInfo}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PluginCallerAccessTest {

	static final List<RecordLookup.Caller> CALLERS = new ArrayList<>();

	@TestConfiguration
	static class CapturingLookup {

		@Bean
		@Primary
		RecordLookup capturing() {
			return new RecordLookup() {
				@Override
				public Answer find(Caller caller, String schema, Map<String, Object> match, LocalDate activeOn) {
					CALLERS.add(caller);
					return Answer.FOUND;
				}
			};
		}
	}

	@Autowired
	MockMvc mvc;

	@Test
	void theTokenInsideRequestInfoReachesTheLookUpAndUserDetailsDoNot() throws Exception {
		CALLERS.clear();
		String req = """
				{"requestInfo":{"apiId":"public-service","authToken":"tok-123",
				   "userInfo":{"uuid":"u-1","name":"Applicant Name","mobileNumber":"+258840000000","emailId":"a@b.c"}},
				 "context":{"tenantId":"SKMZ1","serviceCode":"ANIMAL_MOVEMENT","applicationNumber":"A-1","action":"ACTION_1"},
				 "config":{"locale":"en"},
				 "application":{"serviceDetails":{"movementCategory":{"selected":["slaughter.cattle"]},"originDistrict":"D1",
				   "fromRestrictedZone":"NO","movementDate":"2099-01-10","transporterType":"COMMERCIAL_TRANSPORTER",
				   "transporterRegNo":"MZ-TR-0001","destinationPremisesType":"SLAUGHTERHOUSE","destinationEstablishmentRegNo":"MZ-SH-0001"}}}""";
		mvc.perform(post("/v1/studio/_plugin").contentType(MediaType.APPLICATION_JSON).content(req))
			.andExpect(status().isOk());
		assertThat(CALLERS).isNotEmpty();
		assertThat(CALLERS).allSatisfy(c -> {
			assertThat(c.authorization()).isEqualTo("Bearer tok-123");
			assertThat(c.userId()).isEqualTo("u-1");
			assertThat(c.tenantId()).isEqualTo("SKMZ1");
		});
		assertThat(CALLERS.toString()).doesNotContain("Applicant Name", "+258840000000", "a@b.c");
	}
}
