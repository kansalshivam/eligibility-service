package org.egov.eligibility.client;

import org.egov.eligibility.client.RecordLookup.Answer;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Reading DIGIT 3.0 Registry records ({@code RegistryData}: {@code isActive}, {@code effectiveFrom},
 * {@code effectiveTo}, {@code data}). Shared by the real client and the stand-in so both decide "active on a date"
 * the same way.
 */
final class RegistryRecords {

	private RegistryRecords() {
	}

	/**
	 * Whether a record is active on {@code day}: {@code isActive} is not false, {@code effectiveFrom} (if any) is on
	 * or before the day, and {@code effectiveTo} (if any) is after the day.
	 */
	static boolean activeOn(Map<?, ?> record, LocalDate day) {
		Object active = record.get("isActive");
		if (Boolean.FALSE.equals(active) || "false".equals(String.valueOf(active))) {
			return false;
		}
		if (day == null) {
			return true;
		}
		LocalDate from = date(record.get("effectiveFrom"));
		LocalDate to = date(record.get("effectiveTo"));
		if (from != null && from.isAfter(day)) {
			return false;
		}
		return to == null || to.isAfter(day);
	}

	/** Whether every match field equals the record's {@code data} field (compared as trimmed text). */
	static boolean matches(Map<?, ?> record, Map<String, Object> match) {
		Object data = record.get("data");
		if (!(data instanceof Map<?, ?> fields)) {
			return false;
		}
		for (Map.Entry<String, Object> e : match.entrySet()) {
			Object v = fields.get(e.getKey());
			if (v == null || !String.valueOf(v).trim().equals(String.valueOf(e.getValue()).trim())) {
				return false;
			}
		}
		return true;
	}

	/** FOUND, NOT_FOUND, or UNAVAILABLE when a matching record has a date that cannot be read. */
	static Answer find(List<?> records, Map<String, Object> match, LocalDate day) {
		Answer answer = Answer.NOT_FOUND;
		for (Object r : records) {
			try {
				if (r instanceof Map<?, ?> m && matches(m, match) && activeOn(m, day)) {
					return Answer.FOUND;
				}
			}
			catch (DateTimeException e) {
				answer = Answer.UNAVAILABLE;
			}
		}
		return answer;
	}

	/** The day, or null when none is given. Throws {@link DateTimeException} when it cannot be read. */
	static LocalDate date(Object v) {
		if (v == null) {
			return null;
		}
		if (v instanceof Number n) {
			return Instant.ofEpochMilli(n.longValue()).atOffset(ZoneOffset.UTC).toLocalDate();
		}
		String s = String.valueOf(v).trim();
		if (s.isEmpty()) {
			return null;
		}
		return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
	}
}
