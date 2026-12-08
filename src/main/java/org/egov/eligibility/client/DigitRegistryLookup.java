package org.egov.eligibility.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Asks the DIGIT 3.0 Registry: {@code POST {registry}/registry/v3/{schema}/data/_search} with equality
 * {@code filters}, the caller's own token, {@code X-Tenant-ID} and {@code X-User-ID} (the same headers LnP's
 * institution check sends). The registry decides access; this service only reads the yes/no from the result.
 *
 * <p>Any failure (not reachable, 4xx, 5xx, timeout, an answer that cannot be read) answers {@link Answer#UNAVAILABLE}, so the rule becomes
 * "a person needs to check" and the application is never blocked or passed because a registry was down.
 */
public class DigitRegistryLookup implements RecordLookup {

	private static final Logger log = LoggerFactory.getLogger(DigitRegistryLookup.class);

	/** How many records to read per question. */
	private static final int PAGE = 20;

	private final RestClient client;

	public DigitRegistryLookup(String baseUrl, Duration timeout) {
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(timeout);
		factory.setReadTimeout(timeout);
		// Buffered: sends Content-Length, not a chunked body; some gateways refuse chunked requests.
		this.client = RestClient.builder().baseUrl(baseUrl.replaceAll("/+$", "")).requestFactory(new BufferingClientHttpRequestFactory(factory)).build();
	}

	@Override
	public Answer find(Caller caller, String schema, Map<String, Object> match, LocalDate activeOn) {
		try {
			Map<?, ?> body = client.post()
				.uri("/registry/v3/{schema}/data/_search", schema)
				.contentType(MediaType.APPLICATION_JSON)
				.headers(h -> {
					if (caller.authorization() != null) {
						h.set("Authorization", caller.authorization());
					}
					if (caller.tenantId() != null) {
						h.set("X-Tenant-ID", caller.tenantId());
					}
					if (caller.userId() != null) {
						h.set("X-User-ID", caller.userId());
					}
				})
				.body(Map.of("filters", match, "limit", PAGE, "offset", 0))
				.retrieve()
				.body(Map.class);
			if (body == null || !body.containsKey("data")) {
				return Answer.UNAVAILABLE;
			}
			if (body.get("data") == null) {
				return Answer.NOT_FOUND;
			}
			if (!(body.get("data") instanceof List<?> records)) {
				return Answer.UNAVAILABLE;
			}
			Answer answer = RegistryRecords.find(records, match, activeOn);
			// A full page without a match: there may be more records, so this is not a "no".
			return answer == Answer.NOT_FOUND && records.size() >= PAGE ? Answer.UNAVAILABLE : answer;
		}
		catch (RuntimeException e) {
			// Field values are not logged: they can be personal (a registration number names a business).
			log.warn("registry lookup unavailable: schema={} fields={} cause={}", schema, match.keySet(),
					e.getClass().getSimpleName());
			return Answer.UNAVAILABLE;
		}
	}
}
