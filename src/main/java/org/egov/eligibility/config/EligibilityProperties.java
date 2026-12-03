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
		Registry registry, Ui ui) {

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
}
