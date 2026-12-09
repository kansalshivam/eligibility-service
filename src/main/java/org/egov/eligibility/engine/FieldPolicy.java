package org.egov.eligibility.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which answers an eligibility rule may read.
 *
 * <ul>
 * <li><b>Never read:</b> the applicant's name, phone number and email, plus any field the install adds
 * ({@code FIELDS_DENIED}). They say who a person is, not whether the person qualifies. A rule set that reads one is
 * refused, and the block drops them from what a caller sends before any rule runs.</li>
 * <li><b>Needs approval:</b> identity numbers (national ID, passport, tax or voter number), a street-level address or
 * location, and health or disability facts, plus any field the install adds ({@code FIELDS_SENSITIVE}). A rule set may
 * read one only if it lists it in {@code sensitiveFields} with the reason; publishing it needs an approver role.</li>
 * </ul>
 *
 * <p>Matching is on field names, ignoring case, dots, dashes, underscores and spaces: the name, phone and email list
 * matches the last part of a path exactly (so {@code businessName} is not the applicant's name); the identity and health
 * words match any part of a path that contains them (so an animal's {@code diseaseFree} is caught too and needs a reason);
 * an address part under {@code address.} counts unless it is an area such as a district, ward or locality, so a rule about
 * where someone lives still works without approval. A field with a name that says nothing ({@code q17}) is not
 * recognised: the install lists and the review of {@code sensitiveFields} cover that.
 */
public final class FieldPolicy {

	/** What a rule may do with a field. */
	public enum Kind {
		ALLOWED, NEVER_READ, NEEDS_APPROVAL
	}

	private static final Set<String> CONTACT = Set.of("name", "fullname", "firstname", "middlename", "lastname", "surname",
			"applicantname", "mobile", "mobileno", "mobilenumber", "phone", "phoneno", "phonenumber", "telephone",
			"contactnumber", "email", "emailid", "emailaddress");

	private static final Set<String> IDENTITY_EXACT = Set.of("nid", "ssn", "idno", "idnumber", "identitynumber", "idcard",
			"identitycard", "identitydocument", "iddocument", "iddocumentnumber", "documentnumber", "birthcertificatenumber",
			"pan", "pannumber", "taxid", "taxnumber", "taxpayernumber", "voterid", "voteridnumber", "drivinglicencenumber",
			"drivinglicensenumber");

	private static final List<String> IDENTITY_WORDS = List.of("nationalid", "passport", "aadhaar", "aadhar",
			"socialsecurity", "biometric", "fingerprint");

	private static final Set<String> ADDRESS_EXACT = Set.of("address", "street", "streetname", "houseno", "housenumber",
			"doorno", "doornumber", "flatno", "plotno", "plotnumber", "buildingname", "buildingno", "landmark", "pincode",
			"postcode", "postalcode", "zipcode", "zip", "latitude", "longitude", "lat", "lng", "lon", "geolocation", "geocode",
			"gps", "coordinates", "geometry");

	/** Parts of an address that name an area, not a home: reading them needs no approval. */
	private static final Set<String> AREA = Set.of("country", "state", "province", "region", "district", "city", "town",
			"municipality", "ward", "locality", "village", "zone", "boundary", "boundarycode", "tenantid");

	private static final List<String> HEALTH_WORDS = List.of("health", "medical", "disab", "diagnos", "illness", "disease",
			"pregnan", "bloodgroup", "bloodtype", "handicap", "impairment", "vaccin");

	/** Health words too short to match inside other words ({@code archived} is not about health). */
	private static final Set<String> HEALTH_EXACT = Set.of("hiv", "hivstatus");

	private static volatile Set<String> extraDenied = Set.of();

	private static volatile Set<String> extraSensitive = Set.of();

	private FieldPolicy() {
	}

	/** Adds the install's own field names (comma-separated) to the two lists. Called once at start-up. */
	public static void install(String denied, String sensitive) {
		extraDenied = names(denied);
		extraSensitive = names(sensitive);
	}

	/** The install's own additions, for {@code /v1/info}. */
	public static Map<String, Object> describe() {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("neverRead", "name, phone number, email" + (extraDenied.isEmpty() ? "" : ", and " + String.join(", ",
				extraDenied.stream().sorted().toList())));
		out.put("needsApproval", "identity numbers, street-level address or location, health and disability"
				+ (extraSensitive.isEmpty() ? "" : ", and " + String.join(", ", extraSensitive.stream().sorted().toList())));
		return out;
	}

	/** The applicant's name, phone number or email (the built-in list), by the last part of the path. */
	public static boolean isContact(String fieldPath) {
		return fieldPath != null && CONTACT.contains(norm(last(fieldPath)));
	}

	public static Kind kindOf(String fieldPath) {
		if (fieldPath == null || fieldPath.isBlank()) {
			return Kind.ALLOWED;
		}
		String[] parts = fieldPath.split("\\.");
		if (isContact(fieldPath) || listed(extraDenied, fieldPath, parts)) {
			return Kind.NEVER_READ;
		}
		if (listed(extraSensitive, fieldPath, parts)) {
			return Kind.NEEDS_APPROVAL;
		}
		for (String raw : parts) {
			String p = norm(raw);
			if (IDENTITY_EXACT.contains(p) || HEALTH_EXACT.contains(p) || IDENTITY_WORDS.stream().anyMatch(p::contains)
					|| HEALTH_WORDS.stream().anyMatch(p::contains)) {
				return Kind.NEEDS_APPROVAL;
			}
		}
		String lastPart = norm(parts[parts.length - 1]);
		if (ADDRESS_EXACT.contains(lastPart) || (lastPart.contains("address") && !lastPart.contains("email"))) {
			return Kind.NEEDS_APPROVAL;
		}
		boolean underAddress = false;
		for (int i = 0; i < parts.length - 1; i++) {
			underAddress |= norm(parts[i]).contains("address");
		}
		return underAddress && !AREA.contains(lastPart) ? Kind.NEEDS_APPROVAL : Kind.ALLOWED;
	}

	/**
	 * A copy of the answers without the fields that are never read, at any depth (also inside list items). The caller's
	 * own objects are not changed. Fields that need approval stay: the rule set decides, and it is refused unless it lists
	 * them.
	 */
	@SuppressWarnings("unchecked")
	public static <T> T withoutNeverRead(T node) {
		if (node instanceof Map<?, ?> map) {
			Map<Object, Object> out = new LinkedHashMap<>();
			map.forEach((k, v) -> {
				String key = String.valueOf(k);
				if (!isContact(key) && !listed(extraDenied, key, new String[] { key })) {
					out.put(k, withoutNeverRead(v));
				}
			});
			return (T) out;
		}
		if (node instanceof List<?> list) {
			List<Object> out = new ArrayList<>(list.size());
			list.forEach(v -> out.add(withoutNeverRead(v)));
			return (T) out;
		}
		return node;
	}

	private static boolean listed(Set<String> names, String path, String[] parts) {
		if (names.isEmpty()) {
			return false;
		}
		if (names.contains(norm(path))) {
			return true;
		}
		for (String p : parts) {
			if (names.contains(norm(p))) {
				return true;
			}
		}
		return false;
	}

	private static Set<String> names(String csv) {
		if (csv == null || csv.isBlank()) {
			return Set.of();
		}
		Set<String> out = new java.util.HashSet<>();
		for (String s : csv.split(",")) {
			String n = norm(s);
			if (!n.isEmpty()) {
				out.add(n);
			}
		}
		return Set.copyOf(out);
	}

	private static String last(String path) {
		return path.contains(".") ? path.substring(path.lastIndexOf('.') + 1) : path;
	}

	private static String norm(String s) {
		return s.toLowerCase(Locale.ROOT).replaceAll("[-_.\\s]", "");
	}
}
