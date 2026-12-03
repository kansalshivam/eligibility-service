package org.egov.eligibility.store;

import org.egov.eligibility.model.Model.RuleSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Rule sets as MDMS v2 master data, schema {@code Eligibility.RuleSet} (definition in
 * {@code mdms/Eligibility.RuleSet.schema.json}). Reads with {@code GET /mdms-v2/v2?schemaCode=...} and the headers
 * the live mdms-v2 on DIGIT 3.0 requires ({@code X-Tenant-ID}, {@code X-Client-ID}, {@code X-User-ID}), the same
 * contract LnP's certificate service uses. Only active records are used.
 *
 * <p>Rule sets are read on every check: they are small, and an account's change must apply at once. A cache can be
 * added later if load needs it.
 */
public class MdmsRuleSetStore implements RuleSetStore {

	private static final Logger log = LoggerFactory.getLogger(MdmsRuleSetStore.class);

	public static final String SCHEMA_CODE = "Eligibility.RuleSet";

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
	public Optional<RuleSet> byService(String tenantId, String serviceCode) {
		return RuleSetStore.pick(load(tenantId).stream()
			.filter(rs -> rs.appliesTo() != null && serviceCode.equals(rs.appliesTo().serviceCode()))
			.toList(), tenantId, null);
	}

	@Override
	public List<RuleSet> all(String tenantId) {
		return load(tenantId);
	}

	@Override
	public String publishNote() {
		return "Rule sets live in MDMS. Publishing from this screen into MDMS is a next step; until then a new version "
				+ "is added through MDMS's own screen.";
	}

	private List<RuleSet> load(String tenantId) {
		Map<?, ?> body = client.get()
			.uri(u -> u.path("/mdms-v2/v2").queryParam("schemaCode", SCHEMA_CODE).build())
			.headers(h -> {
				h.set("X-Tenant-ID", tenantId);
				h.set("X-Client-ID", clientId);
				h.set("X-User-ID", userId);
			})
			.retrieve()
			.body(Map.class);
		List<RuleSet> out = new ArrayList<>();
		if (body != null && body.get("mdms") instanceof List<?> records) {
			for (Object r : records) {
				if (r instanceof Map<?, ?> m && !Boolean.FALSE.equals(m.get("isActive")) && m.get("data") != null) {
					try {
						out.add(json.convertValue(m.get("data"), RuleSet.class));
					}
					catch (RuntimeException e) {
						log.warn("skipping unreadable rule set record id={}: {}", m.get("id"), e.getMessage());
					}
				}
			}
		}
		return out;
	}
}
