package org.egov.eligibility.repository;

import org.egov.eligibility.dto.Model.Published;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Rule sets as MDMS v2 master data, schema {@code Eligibility.RuleSet} (definition in
 * {@code deploy/mdms/Eligibility.RuleSet.schema.json}). Reads with {@code GET /mdms-v2/v2?schemaCode=...} and the headers
 * the live mdms-v2 on DIGIT 3.0 requires ({@code X-Tenant-ID}, {@code X-Client-ID}, {@code X-User-ID}), the same
 * contract LnP's certificate service uses. Only active records are used. When MDMS cannot be read, the caller gets
 * {@code ELIGIBILITY_RULES_UNAVAILABLE} (503), never an empty list that would look like "no rules".
 *
 * <p>Rule sets are read on every check: they are small, and an account's change must apply at once. A cache can be
 * added later if load needs it.
 */
public class MdmsRuleSetStore implements RuleSetStore {

	private static final Logger log = LoggerFactory.getLogger(MdmsRuleSetStore.class);

	public static final String SCHEMA_CODE = "Eligibility.RuleSet";

	/** Records per request: the most MDMS gives at once. */
	private static final int PAGE_SIZE = 1000;

	private final RestClient client;

	private final ObjectMapper json;

	private final String clientId;

	private final String userId;

	public MdmsRuleSetStore(String baseUrl, Duration timeout, ObjectMapper json, String clientId, String userId) {
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(timeout);
		factory.setReadTimeout(timeout);
		// Buffered: sends Content-Length, not a chunked body; some gateways refuse chunked requests.
		this.client = RestClient.builder().baseUrl(baseUrl.replaceAll("/+$", "")).requestFactory(new BufferingClientHttpRequestFactory(factory)).build();
		this.json = json;
		this.clientId = clientId;
		this.userId = userId;
	}

	@Override
	public Optional<RuleSet> byCode(String tenantId, String code, Integer version) {
		return RuleSetStore.pick(load(tenantId).stream().filter(rs -> code.equals(rs.code())).toList(), tenantId,
				version);
	}

	@Override
	public Optional<RuleSet> byService(String tenantId, String serviceCode, Integer version) {
		return RuleSetStore.pick(load(tenantId).stream()
			.filter(rs -> rs.appliesTo() != null && serviceCode.equals(rs.appliesTo().serviceCode()))
			.toList(), tenantId, version);
	}

	@Override
	public List<RuleSet> all(String tenantId) {
		return load(tenantId);
	}

	@Override
	public boolean canPublish() {
		return true;
	}

	@Override
	public String publishNote() {
		return "Each publish adds a new version in MDMS. Published versions are never changed.";
	}

	/**
	 * Adds the rule set to MDMS as the next version for the account: one higher than any version of that code that MDMS's
	 * search returns for the account, switched-off ones included (a search without {@code isActive} returns both). MDMS refuses a second record with the same
	 * code and version (the schema's {@code x-unique}); if someone published at the same moment, the versions are read
	 * again and the write is tried once more. The write carries the publisher's own login, so MDMS's own access check applies
	 * to that person. MDMS records the writer as {@code X-Client-ID} (this service); who published is kept in the rule set's
	 * own {@code published} record.
	 */
	@Override
	public RuleSet publish(String tenantId, RuleSet ruleSet, Published published, String authorization) {
		RuleSetStore.requireSafeIds(tenantId, ruleSet.code());
		for (int attempt = 1; ; attempt++) {
			int next = highestVersion(tenantId, ruleSet.code()) + 1;
			RuleSet saved = ruleSet.asPublished(next, tenantId, published);
			Map<String, Object> record = new LinkedHashMap<>();
			record.put("tenantId", tenantId);
			record.put("schemaCode", SCHEMA_CODE);
			record.put("data", json.convertValue(saved, Map.class));
			record.put("isActive", true);
			try {
				client.post()
					.uri("/mdms-v2/v2")
					.contentType(MediaType.APPLICATION_JSON)
					.headers(h -> {
						h.set("X-Tenant-ID", tenantId);
						h.set("X-Client-ID", clientId);
						h.set("X-User-ID", published != null && published.by() != null ? published.by() : userId);
						if (authorization != null && !authorization.isBlank()) {
							h.set("Authorization", authorization);
						}
					})
					.body(Map.of("Mdms", List.of(record)))
					.retrieve()
					.toBodilessEntity();
				return saved;
			}
			catch (RestClientResponseException e) {
				boolean duplicate = e.getStatusCode().value() == 409
						|| e.getResponseBodyAsString().toUpperCase(java.util.Locale.ROOT).contains("DUPLICATE");
				if (duplicate && attempt < 2) {
					continue;
				}
				if (duplicate) {
					throw new ApiException(409, "ELIGIBILITY_PUBLISH_CONFLICT",
							"Someone else published these rules at the same moment. Open them again and publish once more.");
				}
				log.warn("MDMS refused the rule set {} v{}: HTTP {}", ruleSet.code(), next, e.getStatusCode().value());
				throw new ApiException(503, "ELIGIBILITY_PUBLISH_FAILED", "MDMS refused to save the rules (HTTP "
						+ e.getStatusCode().value() + "). Nothing was saved.");
			}
			catch (RuntimeException e) {
				log.warn("rule set {} could not be written to MDMS: {}", ruleSet.code(), e.getClass().getSimpleName());
				throw new ApiException(503, "ELIGIBILITY_PUBLISH_FAILED",
						"MDMS could not be reached to save the rules. It may or may not have been saved: open the rules again "
								+ "to see the newest version before publishing again.");
			}
		}
	}

	/** The highest version of {@code code} in the account's search results, active or not; 0 when there is none. */
	private int highestVersion(String tenantId, String code) {
		int max = 0;
		for (Object r : records(tenantId)) {
			if (r instanceof Map<?, ?> m && m.get("data") instanceof Map<?, ?> data && code.equals(data.get("code"))) {
				Object t = data.get("tenantId");
				boolean applies = t == null || "*".equals(t) || tenantId.equals(t);
				if (applies && data.get("version") instanceof Number v) {
					max = Math.max(max, v.intValue());
				}
			}
		}
		return max;
	}

	private List<RuleSet> load(String tenantId) {
		List<RuleSet> out = new ArrayList<>();
		for (Object r : records(tenantId)) {
			if (r instanceof Map<?, ?> m && !Boolean.FALSE.equals(m.get("isActive")) && m.get("data") != null) {
				try {
					out.add(json.convertValue(m.get("data"), RuleSet.class));
				}
				catch (RuntimeException e) {
					log.warn("skipping unreadable rule set record id={}: {}", m.get("id"), e.getMessage());
				}
			}
		}
		return out;
	}

	/** Every record of the schema, page by page until MDMS's {@code totalCount} is reached (one page without it). */
	private List<Object> records(String tenantId) {
		List<Object> all = new ArrayList<>();
		try {
			while (true) {
				Map<?, ?> body = page(tenantId, all.size());
				if (body == null || !(body.get("mdms") instanceof List<?> batch) || batch.isEmpty()) {
					return all;
				}
				all.addAll(batch);
				if (!(body.get("totalCount") instanceof Number total) || all.size() >= total.intValue()) {
					return all;
				}
			}
		}
		catch (RuntimeException e) {
			log.warn("rule sets could not be read from MDMS: {}", e.getClass().getSimpleName());
			throw new ApiException(503, "ELIGIBILITY_RULES_UNAVAILABLE", "The eligibility rules could not be read right now.");
		}
	}

	private Map<?, ?> page(String tenantId, int offset) {
		return client.get()
			.uri(u -> u.path("/mdms-v2/v2")
				.queryParam("schemaCode", SCHEMA_CODE)
				.queryParam("limit", PAGE_SIZE)
				.queryParam("offset", offset)
				.build())
			.headers(h -> {
				h.set("X-Tenant-ID", tenantId);
				h.set("X-Client-ID", clientId);
				h.set("X-User-ID", userId);
			})
			.retrieve()
			.body(Map.class);
	}
}
