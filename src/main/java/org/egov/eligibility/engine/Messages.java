package org.egov.eligibility.engine;

import java.util.Map;

/**
 * The service's own sentences (not the rule writer's), in English, Portuguese and French. Unknown locales fall back
 * to English. Each has a localisation key so an account can override it through DIGIT localisation.
 */
final class Messages {

	private Messages() {
	}

	private static final Map<String, Map<String, String>> TEXT = Map.ofEntries(
			Map.entry("ELIG_OFFICER_CHECKS", Map.of(
					"en", "An officer checks this.",
					"pt", "Um funcionário verifica isto.",
					"fr", "Un agent vérifie ce point.")),
			Map.entry("ELIG_NEXT_ANSWER", Map.of(
					"en", "Answer the missing question, or an officer will check this.",
					"pt", "Responda à pergunta em falta, ou um funcionário verificará isto.",
					"fr", "Répondez à la question manquante, ou un agent vérifiera ce point.")),
			Map.entry("ELIG_NEXT_OFFICER", Map.of(
					"en", "Check the answer, or an officer will check this.",
					"pt", "Verifique a resposta, ou um funcionário verificará isto.",
					"fr", "Vérifiez la réponse, ou un agent vérifiera ce point.")),
			Map.entry("ELIG_NOT_ENOUGH_INFO", Map.of(
					"en", "Not enough information to check this: %s.",
					"pt", "Não há informação suficiente para verificar isto: %s.",
					"fr", "Pas assez d'informations pour vérifier ce point : %s.")),
			Map.entry("ELIG_UNEXPECTED_VALUE", Map.of(
					"en", "An answer needed for this rule has an unexpected value.",
					"pt", "Uma resposta necessária para esta regra tem um valor inesperado.",
					"fr", "Une réponse nécessaire à cette règle a une valeur inattendue.")),
			Map.entry("ELIG_RECORD_UNAVAILABLE", Map.of(
					"en", "The record could not be checked right now.",
					"pt", "Não foi possível verificar o registo neste momento.",
					"fr", "Le registre n'a pas pu être vérifié pour le moment.")),
			Map.entry("ELIG_SUM_ELIGIBLE", Map.of(
					"en", "All conditions that can be checked are met.",
					"pt", "Todas as condições que podem ser verificadas estão cumpridas.",
					"fr", "Toutes les conditions vérifiables sont remplies.")),
			Map.entry("ELIG_SUM_NOT_ELIGIBLE", Map.of(
					"en", "%d condition(s) not met.",
					"pt", "%d condição(ões) não cumprida(s).",
					"fr", "%d condition(s) non remplie(s).")),
			Map.entry("ELIG_SUM_NEEDS_CHECK", Map.of(
					"en", "%d condition(s) need a person to check.",
					"pt", "%d condição(ões) precisa(m) de verificação por uma pessoa.",
					"fr", "%d condition(s) doivent être vérifiées par une personne.")),
			Map.entry("ELIG_GUIDANCE_ONLY", Map.of(
					"en", "This is guidance only, not a decision.",
					"pt", "Isto é apenas orientação, não uma decisão.",
					"fr", "Ceci est une indication, pas une décision.")));

	static String get(String key, String locale, Object... args) {
		Map<String, String> byLang = TEXT.get(key);
		String lang = locale == null ? "en" : (locale.contains("_") ? locale.substring(0, locale.indexOf('_'))
				: locale.contains("-") ? locale.substring(0, locale.indexOf('-')) : locale).toLowerCase();
		String t = byLang.getOrDefault(lang, byLang.get("en"));
		return args.length == 0 ? t : String.format(t, args);
	}
}
