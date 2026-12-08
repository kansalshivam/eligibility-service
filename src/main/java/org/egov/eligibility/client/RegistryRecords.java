package org.egov.eligibility.client;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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

	static boolean anyActive(List<?> records, Map<String, Object> match, LocalDate day) {
		for (Object r : records) {
			if (r instanceof Map<?, ?> m && matches(m, match) && activeOn(m, day)) {
				return true;
			}
		}
		return false;
	}

	private static LocalDate date(Object v) {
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
		try {
			return s.length() == 10 ? LocalDate.parse(s) : OffsetDateTime.parse(s).toLocalDate();
		}
		catch (RuntimeException e) {
			return null;
		}
	}
}
