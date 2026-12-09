package org.egov.eligibility;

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

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** With the default login setting and no publishing roles set at install, nobody can publish, and the screen says why. */
@SpringBootTest
@AutoConfigureMockMvc
class PublishOffTest {

	@TempDir
	static Path published;

	@DynamicPropertySource
	static void props(DynamicPropertyRegistry r) {
		r.add("eligibility.publish-dir", () -> published.toString());
	}

	@Autowired
	MockMvc mvc;

	@Test
	void noRolesMeansNobodyPublishes() throws Exception {
		mvc.perform(post("/v1/rulesets/_publish").header("X-Tenant-ID", "T").contentType(MediaType.APPLICATION_JSON)
			.content("{\"ruleSet\":{\"code\":\"X\"}}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_PUBLISH_OFF"))
			.andExpect(jsonPath("$.Errors[0].message").value(containsString("PUBLISH_ROLES")));
		mvc.perform(get("/v1/info"))
			.andExpect(jsonPath("$.canPublish").value(false))
			.andExpect(jsonPath("$.publishNote").value(containsString("PUBLISH_ROLES")))
			.andExpect(jsonPath("$.allowedHostOrigins.length()").value(0));
	}
}
