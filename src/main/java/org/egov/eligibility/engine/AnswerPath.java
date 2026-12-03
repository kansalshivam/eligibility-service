package org.egov.eligibility.engine;

import java.util.List;
import java.util.Map;

/**
 * Reads an answer by a dotted path such as {@code transport.vehicleType} or {@code animals.0.species}. LnP
 * certificate details and Studio service details are both nested JSON, so one reader serves both.
 */
public final class AnswerPath {

	private AnswerPath() {
	}

	public static Object get(Map<String, Object> answers, String path) {
		if (answers == null || path == null || path.isBlank()) {
			return null;
		}
		if (answers.containsKey(path)) {
			return answers.get(path);
		}
		Object current = answers;
		for (String part : path.split("\\.")) {
			if (current instanceof Map<?, ?> map) {
				current = map.get(part);
			}
			else if (current instanceof List<?> list && part.matches("\\d+")) {
				int i = Integer.parseInt(part);
				current = i < list.size() ? list.get(i) : null;
			}
			else {
				return null;
			}
			if (current == null) {
				return null;
			}
		}
		return current;
	}
}
