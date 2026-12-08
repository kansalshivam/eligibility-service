package org.egov.eligibility.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Asks LnP whether a licence it issued is valid: "is there a licence of type X with this number, approved, and
 * valid on this date?" Schema in a rule: {@code lnp:<CERTIFICATE_TYPE_CODE>}, for example
 * {@code lnp:FERT_OPERATOR}; match field {@code certificateNumber}.
 *
 * <p>Calls LnP's own search, {@code POST /license/certificate-types/{type}/certificates/search} with
 * {@code certificateNumber}, the caller's token, {@code X-Tenant-ID} and {@code X-User-Id}. LnP decides what the
 * caller may see (a citizen sees their own licences), so only licences the applicant may rely on are found.
 *
 * <p>Valid = status {@code APPROVED} and the date within {@code validFrom}..{@code validUntil} (an absent end means
 * no end). {@code EXPIRED}, {@code SUSPENDED}, {@code REVOKED}, {@code RENEWED} (an older term) and anything still in
 * progress are not valid. Only the yes/no is used; the licence itself is not returned.
 */
public class LnpLicenceLookup implements RecordLookup {

	private static final Logger log = LoggerFactory.getLogger(LnpLicenceLookup.class);

	public static final String PREFIX = "lnp:";

	/** How many licences to read per question. */
	private static final int PAGE = 5;

	private final RestClient client;

	public LnpLicenceLookup(String baseUrl, Duration timeout) {
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(timeout);
		factory.setReadTimeout(timeout);
		// Buffered: sends Content-Length, not a chunked body; some gateways refuse chunked requests.
		this.client = RestClient.builder().baseUrl(baseUrl.replaceAll("/+$", "")).requestFactory(new BufferingClientHttpRequestFactory(factory)).build();
	}

	@Override
	public Answer find(Caller caller, String schema, Map<String, Object> match, LocalDate activeOn) {
		String type = schema.startsWith(PREFIX) ? schema.substring(PREFIX.length()) : schema;
		Object number = match.get("certificateNumber");
		if (number == null) {
			return Answer.UNAVAILABLE;
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("certificateNumber", String.valueOf(number).trim());
		body.put("certificateTypeCode", type);
		body.put("page", 0);
		body.put("size", PAGE);
		try {
			Map<?, ?> response = client.post()
				.uri("/license/certificate-types/{type}/certificates/search", type)
				.contentType(MediaType.APPLICATION_JSON)
				.headers(h -> {
					if (caller.authorization() != null) {
						h.set("Authorization", caller.authorization());
					}
					if (caller.tenantId() != null) {
						h.set("X-Tenant-ID", caller.tenantId());
					}
					h.set("X-User-Id", caller.userId() != null ? caller.userId() : "eligibility-service");
				})
				.body(body)
				.retrieve()
				.body(Map.class);
			if (response == null || !response.containsKey("certificates")) {
				return Answer.UNAVAILABLE;
			}
			if (response.get("certificates") == null) {
				return Answer.NOT_FOUND;
			}
			if (!(response.get("certificates") instanceof List<?> certificates)) {
				return Answer.UNAVAILABLE;
			}
			for (Object c : certificates) {
				if (c instanceof Map<?, ?> cert && valid(cert, String.valueOf(number).trim(), activeOn)) {
					return Answer.FOUND;
				}
			}
			// A full page without a match: there may be more licences, so this is not a "no".
			return certificates.size() >= PAGE ? Answer.UNAVAILABLE : Answer.NOT_FOUND;
		}
		catch (RuntimeException e) {
			log.warn("LnP licence lookup unavailable: type={} cause={}", type, e.getClass().getSimpleName());
			return Answer.UNAVAILABLE;
		}
	}

	static boolean valid(Map<?, ?> cert, String number, LocalDate day) {
		if (!number.equals(String.valueOf(cert.get("certificateNumber")).trim())) {
			return false;
		}
		if (!"APPROVED".equals(String.valueOf(cert.get("status")))) {
			return false;
		}
		if (day == null) {
			return true;
		}
		LocalDate from = RegistryRecords.date(cert.get("validFrom"));
		LocalDate until = RegistryRecords.date(cert.get("validUntil"));
		if (from != null && from.isAfter(day)) {
			return false;
		}
		return until == null || !until.isBefore(day);
	}
}
