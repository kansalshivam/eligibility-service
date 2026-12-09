package org.egov.eligibility.config;

import org.egov.eligibility.engine.EligibilityEngine;
import org.egov.eligibility.engine.FieldPolicy;
import org.egov.eligibility.client.DigitRegistryLookup;
import org.egov.eligibility.client.LnpLicenceLookup;
import org.egov.eligibility.client.RoutingRecordLookup;
import org.egov.eligibility.client.RecordLookup;
import org.egov.eligibility.client.StandInRecordLookup;
import org.egov.eligibility.repository.FileRuleSetStore;
import org.egov.eligibility.repository.MdmsRuleSetStore;
import org.egov.eligibility.repository.RuleSetStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.time.Clock;
import java.util.List;
import java.util.Map;

@Configuration
public class EligibilityConfig {

	/** The install's own additions to the field lists apply from start-up, before any request. */
	public EligibilityConfig(EligibilityProperties props) {
		EligibilityProperties.Fields f = props.fields();
		FieldPolicy.install(f == null ? null : f.denied(), f == null ? null : f.sensitive());
	}

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

	@Bean
	RuleSetStore ruleSetStore(EligibilityProperties props, ObjectMapper json) {
		if (props.store() == EligibilityProperties.Store.MDMS) {
			EligibilityProperties.Mdms m = props.mdms();
			return new MdmsRuleSetStore(m.baseUrl(), m.timeout(), json, m.clientId(), m.userId());
		}
		String dir = props.publishDir();
		return new FileRuleSetStore(json, props.ruleSetLocations(),
				dir == null || dir.isBlank() ? null : java.nio.file.Path.of(dir));
	}

	@Bean
	RecordLookup recordLookup(EligibilityProperties props, ObjectMapper json) throws Exception {
		EligibilityProperties.Registry r = props.registry();
		if ("digit".equalsIgnoreCase(r.mode())) {
			// Registry facts from the DIGIT 3.0 Registry; licence facts ("lnp:<TYPE>") from LnP itself.
			return new RoutingRecordLookup(new DigitRegistryLookup(r.baseUrl(), r.timeout()),
					new LnpLicenceLookup(r.lnpBaseUrl(), r.timeout()));
		}
		Map<String, List<Map<String, Object>>> records = new java.util.LinkedHashMap<>();
		if (r.standinFile() != null && !r.standinFile().isBlank()) {
			Resource res = new DefaultResourceLoader().getResource(r.standinFile());
			if (res.exists()) {
				Map<String, Object> raw;
				try (InputStream in = res.getInputStream()) {
					raw = json.readValue(in, new TypeReference<Map<String, Object>>() {
					});
				}
				// Keep only schema -> list of records; notes such as "_about" are skipped.
				for (Map.Entry<String, Object> e : raw.entrySet()) {
					if (e.getValue() instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map) {
						@SuppressWarnings("unchecked")
						List<Map<String, Object>> typed = (List<Map<String, Object>>) list;
						records.put(e.getKey(), typed);
					}
				}
			}
		}
		return new StandInRecordLookup(records);
	}

	@Bean
	EligibilityEngine eligibilityEngine(RecordLookup records, Clock clock, EligibilityProperties props) {
		return new EligibilityEngine(records, clock, props.registry().lookupBudget());
	}
}
