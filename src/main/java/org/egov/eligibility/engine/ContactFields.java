package org.egov.eligibility.engine;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Answers an eligibility rule may never read: the applicant's name, phone number and email. They identify a person
 * but say nothing about whether the person qualifies, so a rule set that reads one is refused, and the plug-in drops
 * them from what a caller sends before any rule runs.
 *
 * <p>Matching is on the last part of the field path, ignoring case, dots, dashes and underscores, against a fixed
 * list. A business or facility name ({@code businessName}) is not the applicant's own and is not matched.
 */
public final class ContactFields {

	private static final Set<String> NAMES = Set.of("name", "fullname", "firstname", "middlename", "lastname", "surname",
			"applicantname", "mobile", "mobileno", "mobilenumber", "phone", "phoneno", "phonenumber", "telephone",
			"contactnumber", "email", "emailid", "emailaddress");

	private ContactFields() {
	}

	public static boolean isContact(String fieldPath) {
		if (fieldPath == null) {
			return false;
		}
		String last = fieldPath.contains(".") ? fieldPath.substring(fieldPath.lastIndexOf('.') + 1) : fieldPath;
		return NAMES.contains(last.toLowerCase(Locale.ROOT).replaceAll("[-_\s]", ""));
	}

	/**
	 * A copy of the answers without name, phone and email answers, at any depth (also inside list items). The caller's
	 * own objects are not changed.
	 */
	@SuppressWarnings("unchecked")
	public static <T> T without(T node) {
		if (node instanceof Map<?, ?> map) {
			Map<Object, Object> out = new java.util.LinkedHashMap<>();
			map.forEach((k, v) -> {
				if (!isContact(String.valueOf(k))) {
					out.put(k, without(v));
				}
			});
			return (T) out;
		}
		if (node instanceof List<?> list) {
			return (T) list.stream().map(ContactFields::without).toList();
		}
		return node;
	}
}
