package org.egov.eligibility.client;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * An in-memory registry for local runs and tests, holding records in the DIGIT 3.0 {@code RegistryData} shape,
 * grouped by schema code. Never used on a real system.
 */
public class StandInRecordLookup implements RecordLookup {

	private final Map<String, List<Map<String, Object>>> recordsBySchema;

	public StandInRecordLookup(Map<String, List<Map<String, Object>>> recordsBySchema) {
		this.recordsBySchema = recordsBySchema;
	}

	@Override
	public Answer find(Caller caller, String schema, Map<String, Object> match, LocalDate activeOn) {
		List<Map<String, Object>> records = recordsBySchema.get(schema);
		if (records == null) {
			// Same as a registry that does not know the schema: the owner can't answer.
			return Answer.UNAVAILABLE;
		}
		return RegistryRecords.anyActive(records, match, activeOn) ? Answer.FOUND : Answer.NOT_FOUND;
	}
}
