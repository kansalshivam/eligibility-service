package org.egov.eligibility;

import java.time.Duration;
import java.util.List;

import org.egov.eligibility.config.EligibilityProperties;
import org.egov.eligibility.config.EligibilityProperties.Store;
import org.egov.eligibility.config.FrameOrigins;
import org.egov.eligibility.config.PublishAccess;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Settings that would weaken the block stop it at start-up with a plain message, instead of being half-used. */
class SettingsAtStartTest {

	private static EligibilityProperties props(Store store, String login, String roles, String issuer, String jwks,
			List<String> origins) {
		return new EligibilityProperties(store, List.of("classpath:rulesets/"), null,
				new EligibilityProperties.Mdms("http://mdms", "c", "u", Duration.ofSeconds(5)),
				new EligibilityProperties.Registry("standin", null, null, Duration.ofSeconds(3), null, Duration.ofMillis(2500)),
				new EligibilityProperties.Ui(origins), new EligibilityProperties.Publish(login, roles, null),
				new EligibilityProperties.Auth(issuer, jwks), new EligibilityProperties.Fields(null, null));
	}

	@Test
	void noLoginIsRefusedWithMdms() {
		assertThatThrownBy(() -> new PublishAccess(props(Store.MDMS, "none", null, null, null, List.of())))
			.hasMessageContaining("PUBLISH_LOGIN=none");
		assertThatThrownBy(() -> new PublishAccess(props(Store.FILE, "maybe", null, null, null, List.of())))
			.hasMessageContaining("token or none");
		assertThatThrownBy(() -> new PublishAccess(props(Store.FILE, "token", "R", "https://h/realms/", "https://h/certs", List.of())))
			.hasMessageContaining("{realm}");
	}

	@Test
	void publishingIsOffUntilRolesAndTheLoginServerAreSet() {
		assertThat(new PublishAccess(props(Store.MDMS, null, null, "https://h/realms/", null, List.of())).offReason())
			.contains("PUBLISH_ROLES");
		assertThat(new PublishAccess(props(Store.MDMS, null, "R", "", null, List.of())).offReason())
			.contains("AUTH_ISSUER_PREFIX");
		assertThat(new PublishAccess(props(Store.MDMS, null, "R", "https://h/realms", null, List.of())).offReason()).isNull();
	}

	@Test
	void anOriginThatIsNotExactlySchemeHostPortStopsTheStart() {
		for (String bad : List.of("https://studio.example/app", "https://studio.example/", "*", "https://a.example; script-src *",
				"studio.example")) {
			assertThatThrownBy(() -> new FrameOrigins(props(Store.FILE, null, null, null, null, List.of(bad))))
				.as(bad).hasMessageContaining("UI_ALLOWED_HOST_ORIGINS");
		}
		assertThat(new FrameOrigins(props(Store.FILE, null, null, null, null,
				List.of(" https://studio.example ", "http://localhost:3000", ""))).origins())
			.containsExactly("https://studio.example", "http://localhost:3000");
	}
}
