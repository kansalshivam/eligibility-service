package org.egov.eligibility.client;

import java.time.LocalDate;
import java.util.Map;

/**
 * Sends each question to the system that owns the fact: {@code lnp:<TYPE>} schemas to LnP (licences LnP issued),
 * everything else to the DIGIT 3.0 Registry.
 */
public class RoutingRecordLookup implements RecordLookup {

	private final RecordLookup registry;

	private final RecordLookup lnp;

	public RoutingRecordLookup(RecordLookup registry, RecordLookup lnp) {
		this.registry = registry;
		this.lnp = lnp;
	}

	@Override
	public Answer find(Caller caller, String schema, Map<String, Object> match, LocalDate activeOn) {
		if (schema != null && schema.startsWith(LnpLicenceLookup.PREFIX)) {
			return lnp.find(caller, schema, match, activeOn);
		}
		return registry.find(caller, schema, match, activeOn);
	}
}
