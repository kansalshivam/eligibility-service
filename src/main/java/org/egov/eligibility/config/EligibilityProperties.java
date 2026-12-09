package org.egov.eligibility.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Settings. Defaults run the service on its own with file rule sets and a stand-in registry; a DIGIT deployment sets
 * {@code store: mdms} and {@code registry.mode: digit} with the hosts from the platform's service-host config.
 *
 * <p>The timeouts are technical (how long to wait for a registry or MDMS), not policy: no eligibility threshold,
 * period or limit is set by this service.
 */
@ConfigurationProperties(prefix = "eligibility")
public record EligibilityProperties(Store store, List<String> ruleSetLocations, String publishDir, Mdms mdms,
		Registry registry, Ui ui, Publish publish, Auth auth, Fields fields) {

	public enum Store {
		FILE, MDMS
	}

	public record Mdms(String baseUrl, String clientId, String userId, Duration timeout) {
	}

	/**
	 * {@code mode}: {@code standin} (records from {@code standinFile}) or {@code digit} (the DIGIT 3.0 Registry, and
	 * LnP at {@code lnpBaseUrl} for "lnp:&lt;TYPE&gt;" licence facts).
	 */
	public record Registry(String mode, String baseUrl, String lnpBaseUrl, Duration timeout, String standinFile,
			Duration lookupBudget) {
	}

	/**
	 * The block's own screens. {@code allowedHostOrigins}: the web addresses (for example the Studio app's origin)
	 * allowed to show these screens in a frame and pass them context. Empty: only this service's own origin.
	 */
	public record Ui(List<String> allowedHostOrigins) {
	}

	/**
	 * Who may publish rules from the rule screen. {@code login}: {@code token} (a DIGIT login is needed; the default) or
	 * {@code none} (no login, for a service on one computer only; refused at start-up with MDMS). {@code roles}: the roles
	 * that may publish, comma-separated; empty means nobody can publish. {@code sensitiveApproverRoles}: the roles that may
	 * also publish rules reading a field that needs approval; empty means such rules cannot be published from the screen.
	 * No role name is built in: the account's own role codes are set at install.
	 */
	public record Publish(String login, String roles, String sensitiveApproverRoles) {
	}

	/**
	 * How a login is checked. {@code issuerPrefix}: the start of the token issuer, followed by the realm, which is the
	 * account (for example {@code https://your-host.org/keycloak/realms/}). {@code jwksUrl}: where the realm's signing
	 * keys are, with {@code {realm}} in it; empty means the issuer followed by {@code /protocol/openid-connect/certs}.
	 */
	public record Auth(String issuerPrefix, String jwksUrl) {
	}

	/**
	 * Fields the install adds to the built-in lists (comma-separated field names, matched like the built-in ones):
	 * {@code denied} are never read; {@code sensitive} need approval.
	 */
	public record Fields(String denied, String sensitive) {
	}
}
