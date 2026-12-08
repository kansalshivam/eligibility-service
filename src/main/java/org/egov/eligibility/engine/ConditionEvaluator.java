package org.egov.eligibility.engine;

import org.egov.eligibility.dto.Model.Condition;
import org.egov.eligibility.dto.Model.ItemCondition;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Evaluates a {@link Condition} against an applicant's answers with three-valued logic.
 *
 * <p>{@link Tri#UNKNOWN} means "cannot be decided from the answers" (a needed answer is missing or has the wrong
 * type). It never becomes a silent yes or no: the rule that hits it answers "a person needs to check".
 *
 * <p>Operators are the ones DIGIT Studio's display logic and the LnP calculator already use, with inclusive and
 * exclusive comparisons named explicitly so "1 to 5" can never be read two ways: {@code equals}, {@code notEquals},
 * {@code greaterThan}, {@code greaterThanOrEqual}, {@code lessThan}, {@code lessThanOrEqual},
 * {@code between} (both ends included), {@code in}, {@code notIn}, {@code contains}, {@code isEmpty},
 * {@code isNotEmpty}, {@code isTrue}, {@code isFalse}. Numbers compare as numbers, ISO dates as dates, everything
 * else as text (case-sensitive, trimmed).
 */
public final class ConditionEvaluator {

	public enum Tri {
		TRUE, FALSE, UNKNOWN;

		static Tri of(boolean b) {
			return b ? TRUE : FALSE;
		}

		Tri negate() {
			return this == UNKNOWN ? UNKNOWN : (this == TRUE ? FALSE : TRUE);
		}
	}

	public static final Set<String> OPERATORS = Set.of("equals", "notEquals", "greaterThan", "greaterThanOrEqual",
			"lessThan", "lessThanOrEqual", "between", "in", "notIn", "contains", "isEmpty", "isNotEmpty", "isTrue",
			"isFalse");

	/** Functions a leaf can apply to its field before comparing. */
	public static final Set<String> FUNCTIONS = Set.of("ageYears", "daysSince", "daysUntil", "count", "sum");

	/** Operators that take no {@code value}. */
	public static final Set<String> UNARY = Set.of("isEmpty", "isNotEmpty", "isTrue", "isFalse");

	private final LocalDate today;

	public ConditionEvaluator(LocalDate today) {
		this.today = today;
	}

	/** Result of an evaluation plus the answer fields it read (for the "facts used" list). */
	public record Evaluation(Tri value, Set<String> fieldsRead, Set<String> fieldsMissing) {
	}

	public Evaluation evaluate(Condition condition, Map<String, Object> answers) {
		Set<String> read = new LinkedHashSet<>();
		Set<String> missing = new LinkedHashSet<>();
		Tri value = eval(condition, answers, read, missing);
		return new Evaluation(value, read, missing);
	}

	private Tri eval(Condition c, Map<String, Object> answers, Set<String> read, Set<String> missing) {
		if (c == null) {
			return Tri.TRUE;
		}
		if (c.all() != null) {
			Tri result = Tri.TRUE;
			for (Condition child : c.all()) {
				Tri t = eval(child, answers, read, missing);
				if (t == Tri.FALSE) {
					return Tri.FALSE;
				}
				if (t == Tri.UNKNOWN) {
					result = Tri.UNKNOWN;
				}
			}
			return result;
		}
		if (c.any() != null) {
			Tri result = Tri.FALSE;
			for (Condition child : c.any()) {
				Tri t = eval(child, answers, read, missing);
				if (t == Tri.TRUE) {
					return Tri.TRUE;
				}
				if (t == Tri.UNKNOWN) {
					result = Tri.UNKNOWN;
				}
			}
			return result;
		}
		if (c.not() != null) {
			return eval(c.not(), answers, read, missing).negate();
		}
		if (c.anyItem() != null) {
			return items(c.anyItem(), answers, read, missing, true);
		}
		if (c.everyItem() != null) {
			return items(c.everyItem(), answers, read, missing, false);
		}
		return leaf(c, answers, read, missing);
	}

	/**
	 * Any / every item of a list matches {@code where}. An empty list: "any" is false, "every" is true. A missing list
	 * is unknown.
	 */
	private Tri items(ItemCondition ic, Map<String, Object> answers, Set<String> read, Set<String> missing,
			boolean any) {
		String list = stripRef(ic.list());
		read.add(list);
		Object v = AnswerPath.get(answers, list);
		if (!(v instanceof List<?> items)) {
			missing.add(list);
			return Tri.UNKNOWN;
		}
		Tri result = any ? Tri.FALSE : Tri.TRUE;
		for (Object item : items) {
			Tri t = evalItem(ic.where(), item, list, read, missing);
			if (any && t == Tri.TRUE) {
				return Tri.TRUE;
			}
			if (!any && t == Tri.FALSE) {
				return Tri.FALSE;
			}
			if (t == Tri.UNKNOWN) {
				result = Tri.UNKNOWN;
			}
		}
		return result;
	}

	@SuppressWarnings("unchecked")
	private Tri evalItem(Condition where, Object item, String list, Set<String> read, Set<String> missing) {
		if (!(item instanceof Map<?, ?> m)) {
			return Tri.UNKNOWN;
		}
		Set<String> subRead = new LinkedHashSet<>();
		Set<String> subMissing = new LinkedHashSet<>();
		Tri t = eval(where, (Map<String, Object>) m, subRead, subMissing);
		subRead.forEach(f -> read.add(list + "." + f));
		subMissing.forEach(f -> missing.add(list + "." + f));
		return t;
	}

	/** The value a function computes from the field, or {@code null} when it cannot be computed. */
	private Object compute(Condition c, Map<String, Object> answers, Set<String> read, Set<String> missing) {
		String field = stripRef(c.field());
		Object raw = AnswerPath.get(answers, field);
		switch (c.fn()) {
			case "ageYears", "daysSince", "daysUntil" -> {
				LocalDate date = asDate(raw);
				LocalDate asOf = c.asOf() == null ? today : dateOf(c.asOf(), answers, read, missing);
				if (date == null || asOf == null) {
					if (date == null) {
						missing.add(field);
					}
					return null;
				}
				return switch (c.fn()) {
					case "ageYears" -> Period.between(date, asOf).getYears();
					case "daysSince" -> ChronoUnit.DAYS.between(date, asOf);
					default -> ChronoUnit.DAYS.between(asOf, date);
				};
			}
			case "count" -> {
				if (!(raw instanceof List<?> items)) {
					missing.add(field);
					return null;
				}
				if (c.where() == null) {
					return items.size();
				}
				int n = 0;
				for (Object item : items) {
					Tri t = evalItem(c.where(), item, field, read, missing);
					if (t == Tri.UNKNOWN) {
						return null;
					}
					if (t == Tri.TRUE) {
						n++;
					}
				}
				return n;
			}
			case "sum" -> {
				if (!(raw instanceof List<?> items)) {
					missing.add(field);
					return null;
				}
				BigDecimal total = BigDecimal.ZERO;
				for (Object item : items) {
					Object v = item instanceof Map<?, ?> m ? m.get(c.of()) : null;
					BigDecimal n = asNumber(v);
					read.add(field + "." + c.of());
					if (n == null) {
						missing.add(field + "." + c.of());
						return null;
					}
					total = total.add(n);
				}
				return total;
			}
			default -> {
				return null;
			}
		}
	}

	private LocalDate dateOf(String ref, Map<String, Object> answers, Set<String> read, Set<String> missing) {
		if ("$today".equals(ref)) {
			return today;
		}
		if (ref.startsWith("$.")) {
			String f = stripRef(ref);
			read.add(f);
			LocalDate d = asDate(AnswerPath.get(answers, f));
			if (d == null) {
				missing.add(f);
			}
			return d;
		}
		return asDate(ref);
	}

	private Tri leaf(Condition c, Map<String, Object> answers, Set<String> read, Set<String> missing) {
		String field = stripRef(c.field());
		read.add(field);
		String op = c.op();
		Object actual;
		if (c.fn() != null) {
			actual = compute(c, answers, read, missing);
			if (actual == null) {
				return Tri.UNKNOWN;
			}
		}
		else {
			actual = AnswerPath.get(answers, field);
			// Emptiness is decidable even when the answer is absent.
			if ("isEmpty".equals(op)) {
				return Tri.of(isEmpty(actual));
			}
			if ("isNotEmpty".equals(op)) {
				return Tri.of(!isEmpty(actual));
			}
			if (isEmpty(actual)) {
				missing.add(field);
				return Tri.UNKNOWN;
			}
		}
		if ("isTrue".equals(op) || "isFalse".equals(op)) {
			Boolean b = asBoolean(actual);
			if (b == null) {
				return Tri.UNKNOWN;
			}
			return Tri.of("isTrue".equals(op) == b);
		}

		Object expected = resolveValue(c.value(), answers, read, missing);
		if (expected == null) {
			return Tri.UNKNOWN;
		}
		return switch (op) {
			case "equals" -> compareEq(actual, expected);
			case "notEquals" -> compareEq(actual, expected).negate();
			case "greaterThan" -> order(actual, expected, cmp -> cmp > 0);
			case "greaterThanOrEqual" -> order(actual, expected, cmp -> cmp >= 0);
			case "lessThan" -> order(actual, expected, cmp -> cmp < 0);
			case "lessThanOrEqual" -> order(actual, expected, cmp -> cmp <= 0);
			case "between" -> between(actual, expected);
			case "in" -> inList(actual, expected);
			case "notIn" -> notInList(actual, expected);
			case "contains" -> contains(actual, expected);
			default -> Tri.UNKNOWN;
		};
	}

	private Object resolveValue(Object value, Map<String, Object> answers, Set<String> read, Set<String> missing) {
		if (value instanceof String s) {
			if ("$today".equals(s)) {
				return today.toString();
			}
			if (s.startsWith("$.")) {
				String ref = stripRef(s);
				read.add(ref);
				Object v = AnswerPath.get(answers, ref);
				if (isEmpty(v)) {
					missing.add(ref);
					return null;
				}
				return v;
			}
		}
		if (value instanceof List<?> list) {
			List<Object> out = new ArrayList<>(list.size());
			for (Object item : list) {
				Object r = resolveValue(item, answers, read, missing);
				if (r == null) {
					return null;
				}
				out.add(r);
			}
			return out;
		}
		return value;
	}

	static String stripRef(String field) {
		if (field == null) {
			return "";
		}
		return field.startsWith("$.") ? field.substring(2) : field;
	}

	static boolean isEmpty(Object v) {
		if (v == null) {
			return true;
		}
		if (v instanceof String s) {
			return s.isBlank();
		}
		if (v instanceof Collection<?> c) {
			return c.isEmpty();
		}
		if (v instanceof Map<?, ?> m) {
			return m.isEmpty();
		}
		return false;
	}

	private Tri compareEq(Object actual, Object expected) {
		Integer cmp = compare(actual, expected);
		if (cmp != null) {
			return Tri.of(cmp == 0);
		}
		if (isGroup(actual) != isGroup(expected)) {
			// A list compared with a single value: the wrong type, so not a yes or no.
			return Tri.UNKNOWN;
		}
		// Yes/no matching only when one side really is a boolean (a checkbox), so enum codes such as "NO" and
		// "no" stay different values.
		if (actual instanceof Boolean || expected instanceof Boolean) {
			Boolean a = asBoolean(actual);
			Boolean e = asBoolean(expected);
			if (a != null && e != null) {
				return Tri.of(a.equals(e));
			}
		}
		return Tri.of(text(actual).equals(text(expected)));
	}

	private static boolean isGroup(Object v) {
		return v instanceof Collection<?> || v instanceof Map<?, ?>;
	}

	private interface CmpTest {
		boolean test(int cmp);
	}

	private Tri order(Object actual, Object expected, CmpTest test) {
		Integer cmp = compare(actual, expected);
		return cmp == null ? Tri.UNKNOWN : Tri.of(test.test(cmp));
	}

	private Tri between(Object actual, Object expected) {
		if (!(expected instanceof List<?> range) || range.size() != 2) {
			return Tri.UNKNOWN;
		}
		Integer low = compare(actual, range.get(0));
		Integer high = compare(actual, range.get(1));
		if (low == null || high == null) {
			return Tri.UNKNOWN;
		}
		return Tri.of(low >= 0 && high <= 0);
	}

	private Tri inList(Object actual, Object expected) {
		if (!(expected instanceof Collection<?> options)) {
			return Tri.UNKNOWN;
		}
		if (actual instanceof Collection<?> many) {
			// A multi-select answer is "in" the list when every chosen option is in it.
			for (Object one : many) {
				if (inList(one, expected) != Tri.TRUE) {
					return Tri.FALSE;
				}
			}
			return Tri.TRUE;
		}
		for (Object option : options) {
			if (compareEq(actual, option) == Tri.TRUE) {
				return Tri.TRUE;
			}
		}
		return Tri.FALSE;
	}

	/** A multi-select answer is "not in" the list when none of the chosen options is in it. */
	private Tri notInList(Object actual, Object expected) {
		if (actual instanceof Collection<?> many) {
			for (Object one : many) {
				if (inList(one, expected) != Tri.FALSE) {
					return inList(one, expected).negate();
				}
			}
			return Tri.TRUE;
		}
		return inList(actual, expected).negate();
	}

	private Tri contains(Object actual, Object expected) {
		if (actual instanceof Collection<?> many) {
			for (Object one : many) {
				if (compareEq(one, expected) == Tri.TRUE) {
					return Tri.TRUE;
				}
			}
			return Tri.FALSE;
		}
		return Tri.of(text(actual).contains(text(expected)));
	}

	/** Numeric or date comparison, or {@code null} when the two values are not comparable that way. */
	static Integer compare(Object a, Object b) {
		BigDecimal na = asNumber(a);
		BigDecimal nb = asNumber(b);
		if (na != null && nb != null) {
			return na.compareTo(nb);
		}
		LocalDate da = asDate(a);
		LocalDate db = asDate(b);
		if (da != null && db != null) {
			return da.compareTo(db);
		}
		return null;
	}

	static BigDecimal asNumber(Object v) {
		if (v instanceof Number n) {
			return new BigDecimal(n.toString());
		}
		if (v instanceof String s) {
			String t = s.trim();
			if (t.matches("[-+]?\\d+(\\.\\d+)?")) {
				return new BigDecimal(t);
			}
		}
		return null;
	}

	static LocalDate asDate(Object v) {
		if (!(v instanceof String s)) {
			return null;
		}
		String t = s.trim();
		try {
			if (t.length() == 10) {
				return LocalDate.parse(t);
			}
			if (t.length() > 10 && t.charAt(10) == 'T') {
				return OffsetDateTime.parse(t).toLocalDate();
			}
		}
		catch (DateTimeParseException e) {
			try {
				return LocalDate.parse(t.substring(0, 10));
			}
			catch (DateTimeParseException ignored) {
				return null;
			}
		}
		return null;
	}

	static Boolean asBoolean(Object v) {
		if (v instanceof Boolean b) {
			return b;
		}
		if (v instanceof String s) {
			String t = s.trim().toLowerCase();
			if (t.equals("true") || t.equals("yes")) {
				return true;
			}
			if (t.equals("false") || t.equals("no")) {
				return false;
			}
		}
		return null;
	}

	private static String text(Object v) {
		return v == null ? "" : String.valueOf(v).trim();
	}
}
