package org.egov.eligibility;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The rule editor's publish path and the block's info, with publishing switched on to a temporary folder and no login
 * (the set-up for one computer; the login itself is tested in {@link PublishLoginTest}).
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublishAndInfoTest {

	@TempDir
	static Path published;

	@DynamicPropertySource
	static void props(DynamicPropertyRegistry r) {
		r.add("eligibility.publish-dir", () -> published.toString());
		r.add("eligibility.ui.allowed-host-origins", () -> "https://studio.example.test, ");
		r.add("eligibility.publish.login", () -> "none");
	}

	@Autowired
	MockMvc mvc;

	private static final String RULE_SET = """
			{"ruleSet":{"code":"TEST_AGE_RULES","appliesTo":{"product":"STUDIO","serviceCode":"TEST_SERVICE"},"rules":[
			 {"id":"A","kind":"ANSWER","label":{"text":{"en":"18 or older"}},"source":{"text":{"en":"Test law s.1"}},
			  "check":{"field":"dob","fn":"ageYears","op":"greaterThanOrEqual","value":18},
			  "failReason":{"text":{"en":"Under 18."}},"nextStep":{"text":{"en":"Ask a guardian."}}}]}}""";

	@Test
	void publishingAddsANewVersionEachTimeAndNeverOverwrites() throws Exception {
		mvc.perform(post("/v1/rulesets/_publish").header("X-Tenant-ID", "TESTTENANT")
			.contentType(MediaType.APPLICATION_JSON).content(RULE_SET))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.ruleSetCode").value("TEST_AGE_RULES"))
			.andExpect(jsonPath("$.version").value(1));
		mvc.perform(post("/v1/rulesets/_publish").header("X-Tenant-ID", "TESTTENANT")
			.contentType(MediaType.APPLICATION_JSON).content(RULE_SET.replace("\"value\":18", "\"value\":21")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.version").value(2));
		// Both versions stay readable; the service can pin either.
		mvc.perform(get("/v1/rulesets/TEST_AGE_RULES").param("version", "1").header("X-Tenant-ID", "TESTTENANT"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rules[0].check.value").value(18));
		mvc.perform(get("/v1/rulesets/TEST_AGE_RULES").header("X-Tenant-ID", "TESTTENANT"))
			.andExpect(jsonPath("$.version").value(2))
			.andExpect(jsonPath("$.rules[0].check.value").value(21));
		// Another account does not see them.
		mvc.perform(get("/v1/rulesets/TEST_AGE_RULES").header("X-Tenant-ID", "OTHER"))
			.andExpect(status().isNotFound());
		try (var files = Files.list(published)) {
			assertThat(files.map(p -> p.getFileName().toString()).toList())
				.contains("TESTTENANT.TEST_AGE_RULES.v1.json", "TESTTENANT.TEST_AGE_RULES.v2.json");
		}
		// Who published is kept with the version (here the no-login set-up for one computer).
		assertThat(Files.readString(published.resolve("TESTTENANT.TEST_AGE_RULES.v1.json")))
			.contains("\"published\"", "\"by\" : \"local\"", "\"at\"");
	}

	@Test
	void theScreensMayOnlyBeFramedByTheListedOrigins() throws Exception {
		mvc.perform(get("/ui/rules.html"))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'self' https://studio.example.test;")))
			.andExpect(header().string("X-Content-Type-Options", "nosniff"));
	}

	@Test
	void aRuleSetWithErrorsOrContactFieldsIsNotPublished() throws Exception {
		mvc.perform(post("/v1/rulesets/_publish").header("X-Tenant-ID", "TESTTENANT")
			.contentType(MediaType.APPLICATION_JSON)
			.content(RULE_SET.replace("TEST_AGE_RULES", "TEST_BAD").replace("\"field\":\"dob\"", "\"field\":\"mobileNumber\"")))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.Errors[0].message").value(containsString("phone")));
		mvc.perform(post("/v1/rulesets/_publish").header("X-Tenant-ID", "../x")
			.contentType(MediaType.APPLICATION_JSON).content(RULE_SET))
			.andExpect(status().isBadRequest());
	}

	@Test
	void infoSaysWhatTheBlockIsAndWhoMayFrameItsScreens() throws Exception {
		mvc.perform(get("/v1/info"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.block").value("eligibility"))
			.andExpect(header().string("Content-Security-Policy",
					"frame-ancestors 'self' https://studio.example.test; object-src 'none'; base-uri 'self'"))
			.andExpect(jsonPath("$.contractVersion").value("1.1"))
			.andExpect(jsonPath("$.lookupBudgetMs").value(2500))
			.andExpect(jsonPath("$.rulesReadTimeoutMs").value(5000))
			.andExpect(jsonPath("$.recommendedTimeoutMs").value(5000))
			.andExpect(jsonPath("$.stepModes[0].mode").value("FLAG"))
			.andExpect(jsonPath("$.stepModes[0].required").value(false))
			.andExpect(jsonPath("$.stepModes[1].config.mode").value("STOP"))
			.andExpect(jsonPath("$.stepModes[1].required").value(true))
			.andExpect(jsonPath("$.publishLogin").value(containsString("one computer")))
			.andExpect(jsonPath("$.fieldPolicy.needsApproval").value(containsString("identity numbers")))
			.andExpect(jsonPath("$.screens[0].path").value("/ui/rules.html"))
			.andExpect(jsonPath("$.storesPersonalData").value("none"))
			.andExpect(jsonPath("$.canPublish").value(true))
			.andExpect(jsonPath("$.allowedHostOrigins.length()").value(1))
			.andExpect(jsonPath("$.allowedHostOrigins[0]").value("https://studio.example.test"));
	}
}
