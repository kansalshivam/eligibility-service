package org.egov.eligibility.client;

import java.time.LocalDate;
import java.util.Map;

/**
 * Asks the system that owns a fact a yes/no question: is there a record in {@code schema} matching these fields,
 * active on {@code activeOn}? Only the answer comes back; the record itself is not copied or returned.
 */
public interface RecordLookup {

	enum Answer {
		/** A matching record exists and is active on the date. */
		FOUND,
		/** No matching active record. */
		NOT_FOUND,
		/** The owner could not be asked (not reachable, refused, or timed out). Never treated as yes or no. */
		UNAVAILABLE
	}

	Answer find(Caller caller, String schema, Map<String, Object> match, LocalDate activeOn);

	/** Who is asking, passed through to the registry unchanged (the registry checks access itself). */
	record Caller(String tenantId, String userId, String authorization) {
	}
}
