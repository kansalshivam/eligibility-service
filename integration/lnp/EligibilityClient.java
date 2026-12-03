package org.egov.certificate.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * PROPOSED for LnP's certificate-service (not merged; for review). Calls the eligibility service at apply.
 *
 * <p>Off by default ({@code egov.eligibility.enabled=false}): with it off, apply behaves exactly as today. When on,
 * a licence type with no rule set is not affected (the service answers 404 and this returns {@code null}).
 */
@Component
public class EligibilityClient {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {};

    private final RestTemplate restTemplate;

    @Value("${egov.eligibility.enabled:false}")
    private boolean enabled;

    @Value("${digit.services.eligibility.base-url:http://eligibility-service.egov:8080}")
    private String eligibilityHost;

    public EligibilityClient(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * The check result as returned by the service ({@code outcome}, {@code results}, {@code ruleSet}, ...), or
     * {@code null} when the licence type has no eligibility rules.
     */
    public Map<String, Object> checkAtSubmit(String certificateTypeCode, Map<String, Object> certificateDetail,
            String tenantId, String userId, String accessToken, String locale) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("serviceCode", certificateTypeCode);
        body.put("mode", "SUBMIT");
        body.put("answers", certificateDetail == null ? Map.of() : certificateDetail);
        body.put("locale", locale);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Tenant-ID", tenantId);
        if (userId != null) {
            headers.set("X-User-ID", userId);
        }
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        try {
            return restTemplate.exchange(eligibilityHost + "/eligibility/v1/_check", HttpMethod.POST,
                    new HttpEntity<>(body, headers), MAP_TYPE).getBody();
        } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
            return null; // no rule set for this licence type
        }
    }
}
