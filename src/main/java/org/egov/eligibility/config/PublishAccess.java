package org.egov.eligibility.config;

import java.text.ParseException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.nimbusds.jwt.JWTParser;
import org.egov.eligibility.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * Who may publish rules from the rule screen, checked by the block itself (not only by the gateway).
 *
 * <p>With {@code login: token} (the default) the caller's DIGIT login is checked here: the token's signature against
 * the signing keys of its realm, its expiry, and that its issuer is {@code issuerPrefix + realm}. The realm is the
 * account: rules are published for that account only, and an {@code X-Tenant-ID} that names another account is refused.
 * The caller must hold one of the {@code roles} set at install among the token's realm roles
 * ({@code realm_access.roles}). With no roles set, nobody can publish.
 *
 * <p>With {@code login: none} nothing is checked and the account comes from {@code X-Tenant-ID}: only for the file store
 * on one computer; start-up is refused when that is combined with MDMS.
 */
@Component
public class PublishAccess {

	private static final Logger log = LoggerFactory.getLogger(PublishAccess.class);

	/** Realms (accounts) whose key sets are kept at once; more are dropped and fetched again when needed. */
	private static final int MAX_REALMS = 200;

	/** The person publishing: account, user id, the role that allowed it, and whether they may approve sensitive fields. */
	public record Publisher(String tenantId, String userId, String role, boolean mayApproveSensitive) {
	}

	private final boolean noLogin;

	private final Set<String> roles;

	private final Set<String> approverRoles;

	private final String issuerPrefix;

	private final String jwksUrl;

	private final Map<String, JwtDecoder> decoders = new ConcurrentHashMap<>();

	private final RestTemplate keys;

	public PublishAccess(EligibilityProperties props) {
		EligibilityProperties.Publish p = props.publish();
		String login = p == null || p.login() == null || p.login().isBlank() ? "token" : p.login().trim().toLowerCase();
		if (!login.equals("token") && !login.equals("none")) {
			throw new IllegalStateException("PUBLISH_LOGIN must be token or none, not '" + login + "'.");
		}
		this.noLogin = login.equals("none");
		if (noLogin && props.store() == EligibilityProperties.Store.MDMS) {
			throw new IllegalStateException("PUBLISH_LOGIN=none is only for the file store on one computer; with MDMS a "
					+ "login is always needed. Remove PUBLISH_LOGIN.");
		}
		this.roles = csv(p == null ? null : p.roles());
		this.approverRoles = csv(p == null ? null : p.sensitiveApproverRoles());
		EligibilityProperties.Auth a = props.auth();
		String prefix = a == null || a.issuerPrefix() == null ? "" : a.issuerPrefix().trim();
		this.issuerPrefix = prefix.isEmpty() || prefix.endsWith("/") ? prefix : prefix + "/";
		this.jwksUrl = a == null || a.jwksUrl() == null ? "" : a.jwksUrl().trim();
		if (!jwksUrl.isEmpty() && !jwksUrl.contains("{realm}")) {
			throw new IllegalStateException("AUTH_JWKS_URL must contain {realm}, for example "
					+ "http://keycloak:8080/realms/{realm}/protocol/openid-connect/certs");
		}
		SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
		f.setConnectTimeout(Duration.ofSeconds(3));
		f.setReadTimeout(Duration.ofSeconds(5));
		this.keys = new RestTemplate(f);
		if (noLogin) {
			log.warn("publishing needs no login (PUBLISH_LOGIN=none): use this only on one computer");
		}
	}

	/** Why publishing is off on this installation, or {@code null} when the settings allow it. */
	public String offReason() {
		if (noLogin) {
			return null;
		}
		if (roles.isEmpty()) {
			return "Publishing is off: no role may publish on this installation (set PUBLISH_ROLES).";
		}
		if (issuerPrefix.isEmpty()) {
			return "Publishing is off: logins can't be checked on this installation (set AUTH_ISSUER_PREFIX).";
		}
		return null;
	}

	/** What {@code /v1/info} says about publishing: which login it needs. */
	public String loginNeeded() {
		return noLogin ? "none (one computer only)" : "a DIGIT login with a publishing role";
	}

	/**
	 * Checks the caller. Throws {@code ApiException}: 400 no account (no login mode), 401 no or bad login, 403 wrong
	 * account or no publishing role, 503 the signing keys can't be fetched.
	 */
	public Publisher check(String authorization, String headerTenant) {
		if (noLogin) {
			if (headerTenant == null || headerTenant.isBlank()) {
				throw new ApiException(400, "ELIGIBILITY_HEADER_MISSING", "Missing header X-Tenant-ID.");
			}
			return new Publisher(headerTenant.trim(), "local", "none (no login)", true);
		}
		String token = authorization == null ? "" : authorization.trim();
		if (!token.regionMatches(true, 0, "Bearer ", 0, 7) || token.length() <= 7) {
			throw new ApiException(401, "ELIGIBILITY_LOGIN_REQUIRED", "Sign in to publish rules.");
		}
		token = token.substring(7).trim();
		String realm = realmOf(token);
		Jwt jwt;
		try {
			jwt = decoder(realm).decode(token);
		}
		catch (BadJwtException e) {
			throw new ApiException(401, "ELIGIBILITY_LOGIN_REQUIRED", "The login is not valid or has expired. Sign in again.");
		}
		catch (JwtException e) {
			log.warn("signing keys of realm {} could not be read: {}", realm, e.getClass().getSimpleName());
			throw new ApiException(503, "ELIGIBILITY_LOGIN_UNAVAILABLE", "The login could not be checked right now. Try again.");
		}
		String userId = jwt.getSubject();
		if (userId == null || userId.isBlank()) {
			throw new ApiException(401, "ELIGIBILITY_LOGIN_REQUIRED", "The login does not name a user. Sign in again.");
		}
		// The realm is the account (on DIGIT 3.0 the state tenant code, written in upper case); a header naming the same
		// account in another case is the same account, and the realm is what is used.
		if (headerTenant != null && !headerTenant.isBlank() && !headerTenant.trim().equalsIgnoreCase(realm)) {
			throw new ApiException(403, "ELIGIBILITY_TENANT_MISMATCH",
					"This login is for another account than the one in X-Tenant-ID.");
		}
		Collection<String> held = realmRoles(jwt.getClaims());
		String role = held.stream().filter(roles::contains).sorted().findFirst()
			.orElseThrow(() -> new ApiException(403, "ELIGIBILITY_NOT_ALLOWED", "Your login may not publish rules."));
		return new Publisher(realm, userId, role, held.stream().anyMatch(approverRoles::contains));
	}

	/** The realm in the token's issuer, read before the signature is checked only to pick the realm's keys. */
	private String realmOf(String token) {
		String issuer;
		try {
			issuer = JWTParser.parse(token).getJWTClaimsSet().getIssuer();
		}
		catch (ParseException | RuntimeException e) {
			throw new ApiException(401, "ELIGIBILITY_LOGIN_REQUIRED", "The login could not be read. Sign in again.");
		}
		if (issuer == null || !issuer.startsWith(issuerPrefix)) {
			throw new ApiException(401, "ELIGIBILITY_LOGIN_REQUIRED", "This login was not issued by this installation.");
		}
		String realm = issuer.substring(issuerPrefix.length()).replaceAll("/+$", "");
		if (!realm.matches("[A-Za-z0-9_.-]{1,64}")) {
			throw new ApiException(401, "ELIGIBILITY_LOGIN_REQUIRED", "This login was not issued by this installation.");
		}
		return realm;
	}

	private JwtDecoder decoder(String realm) {
		if (decoders.size() >= MAX_REALMS && !decoders.containsKey(realm)) {
			decoders.clear();
		}
		return decoders.computeIfAbsent(realm, r -> {
			String issuer = issuerPrefix + r;
			String keysAt = jwksUrl.isEmpty() ? issuer + "/protocol/openid-connect/certs" : jwksUrl.replace("{realm}", r);
			NimbusJwtDecoder d = NimbusJwtDecoder.withJwkSetUri(keysAt).restOperations(keys).build();
			d.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
			return d;
		});
	}

	/** Keycloak puts realm roles under {@code realm_access.roles}. */
	static Collection<String> realmRoles(Map<String, Object> claims) {
		if (claims.get("realm_access") instanceof Map<?, ?> access && access.get("roles") instanceof Collection<?> r) {
			return r.stream().map(String::valueOf).toList();
		}
		return List.of();
	}

	private static Set<String> csv(String s) {
		if (s == null || s.isBlank()) {
			return Set.of();
		}
		return Set.copyOf(Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList());
	}
}
