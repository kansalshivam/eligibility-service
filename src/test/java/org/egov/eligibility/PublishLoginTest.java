package org.egov.eligibility;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Publishing with a real signed login, the way a DIGIT 3.0 (Keycloak) token looks: the account is the realm in the
 * issuer, roles are in {@code realm_access.roles}. A small local server plays the realm's key endpoint. Role names here
 * are test values; an install sets its own.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublishLoginTest {

	private static final RSAKey KEY = newKey("good");

	private static final RSAKey OTHER_KEY = newKey("other");

	private static final HttpServer KEYS = keyServer();

	private static final String ISSUER_PREFIX = "http://127.0.0.1:" + KEYS.getAddress().getPort() + "/realms/";

	@TempDir
	static Path published;

	@DynamicPropertySource
	static void props(DynamicPropertyRegistry r) {
		r.add("eligibility.publish-dir", () -> published.toString());
		r.add("eligibility.publish.roles", () -> "TEST_RULE_WRITER");
		r.add("eligibility.publish.sensitive-approver-roles", () -> "TEST_RULE_APPROVER");
		r.add("eligibility.auth.issuer-prefix", () -> ISSUER_PREFIX);
		r.add("eligibility.auth.jwks-url", () -> ISSUER_PREFIX + "{realm}/certs");
	}

	@AfterAll
	static void stop() {
		KEYS.stop(0);
	}

	@Autowired
	MockMvc mvc;

	private static final String RULES = """
			{"ruleSet":{"code":"%s","appliesTo":{"product":"STUDIO","serviceCode":"S"},%s"rules":[
			 {"id":"A","kind":"ANSWER","label":{"text":{"en":"18 or older"}},"source":{"text":{"en":"Test law s.1"}},
			  "check":{"field":"%s","op":"isNotEmpty"},
			  "failReason":{"text":{"en":"Missing."}},"nextStep":{"text":{"en":"Add it."}}}]}}""";

	private static String rules(String code) {
		return RULES.formatted(code, "", "dob");
	}

	private ResultActions publish(String token, String tenantHeader, String body) throws Exception {
		var req = post("/v1/rulesets/_publish").contentType(MediaType.APPLICATION_JSON).content(body);
		if (token != null) {
			req.header("Authorization", "Bearer " + token);
		}
		if (tenantHeader != null) {
			req.header("X-Tenant-ID", tenantHeader);
		}
		return mvc.perform(req);
	}

	@Test
	void aWriterPublishesForTheAccountOfTheirLoginAndIsRecordedAsThePublisher() throws Exception {
		publish(token(KEY, "ACCT1", "user-1", List.of("TEST_RULE_WRITER"), 300), null, rules("LOGIN_OK"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.version").value(1));
		String saved = Files.readString(published.resolve("ACCT1.LOGIN_OK.v1.json"));
		assertThat(saved).contains("\"by\" : \"user-1\"", "\"role\" : \"TEST_RULE_WRITER\"").doesNotContain("sensitiveApprovedBy");
		// The same account in the header is fine; the rules are readable for that account.
		publish(token(KEY, "ACCT1", "user-1", List.of("TEST_RULE_WRITER"), 300), "ACCT1", rules("LOGIN_OK"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.version").value(2));
		mvc.perform(get("/v1/rulesets/LOGIN_OK").header("X-Tenant-ID", "ACCT1")).andExpect(jsonPath("$.version").value(2));
		// The account code in lower case is the same account: published under the realm, as written in the login.
		publish(token(KEY, "ACCT1", "user-1", List.of("TEST_RULE_WRITER"), 300), "acct1", rules("LOGIN_OK"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.version").value(3));
		assertThat(published.resolve("ACCT1.LOGIN_OK.v3.json")).exists();
	}

	@Test
	void noLoginABadLoginOrAnotherIssuerIsRefused() throws Exception {
		publish(null, "ACCT1", rules("LOGIN_NO")).andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_LOGIN_REQUIRED"));
		publish("not-a-token", "ACCT1", rules("LOGIN_NO")).andExpect(status().isUnauthorized());
		// Signed with a key the realm does not have.
		publish(token(OTHER_KEY, "ACCT1", "user-1", List.of("TEST_RULE_WRITER"), 300), null, rules("LOGIN_NO"))
			.andExpect(status().isUnauthorized());
		// Expired.
		publish(token(KEY, "ACCT1", "user-1", List.of("TEST_RULE_WRITER"), -600), null, rules("LOGIN_NO"))
			.andExpect(status().isUnauthorized());
		// From another installation's login server.
		publish(token(KEY, "https://elsewhere.example/realms/ACCT1", "user-1", List.of("TEST_RULE_WRITER"), 300), null,
				rules("LOGIN_NO"))
			.andExpect(status().isUnauthorized());
		assertThat(published.resolve("ACCT1.LOGIN_NO.v1.json")).doesNotExist();
	}

	@Test
	void aLoginWithoutThePublishingRoleOrForAnotherAccountIsRefused() throws Exception {
		publish(token(KEY, "ACCT1", "user-2", List.of("EMPLOYEE"), 300), null, rules("LOGIN_ROLE"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_NOT_ALLOWED"));
		// The header names another account than the login's realm: refused, never published there.
		publish(token(KEY, "ACCT1", "user-1", List.of("TEST_RULE_WRITER"), 300), "ACCT2", rules("LOGIN_ROLE"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_TENANT_MISMATCH"));
		assertThat(published.resolve("ACCT2.LOGIN_ROLE.v1.json")).doesNotExist();
		assertThat(published.resolve("ACCT1.LOGIN_ROLE.v1.json")).doesNotExist();
	}

	@Test
	void rulesReadingASensitiveFieldNeedAnApprover() throws Exception {
		String sensitive = RULES.formatted("LOGIN_SENSITIVE",
				"\"sensitiveFields\":[{\"field\":\"nationalIdNumber\",\"reason\":\"The law asks for a citizen's ID.\"}],",
				"nationalIdNumber");
		publish(token(KEY, "ACCT1", "user-1", List.of("TEST_RULE_WRITER"), 300), null, sensitive)
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_APPROVAL_NEEDED"))
			.andExpect(jsonPath("$.Errors[0].message").value(containsString("nationalIdNumber")));
		publish(token(KEY, "ACCT1", "user-3", List.of("TEST_RULE_WRITER", "TEST_RULE_APPROVER"), 300), null, sensitive)
			.andExpect(status().isOk());
		assertThat(Files.readString(published.resolve("ACCT1.LOGIN_SENSITIVE.v1.json")))
			.contains("\"sensitiveApprovedBy\" : \"user-3\"", "The law asks for a citizen's ID.");
	}

	@Test
	void signingKeysThatCannotBeReadAnswer503NotYesOrNo() throws Exception {
		publish(token(KEY, "BROKEN", "user-1", List.of("TEST_RULE_WRITER"), 300), null, rules("LOGIN_DOWN"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.Errors[0].code").value("ELIGIBILITY_LOGIN_UNAVAILABLE"));
	}

	@Test
	void infoSaysPublishingIsOnAndNeedsALogin() throws Exception {
		mvc.perform(get("/v1/info"))
			.andExpect(jsonPath("$.canPublish").value(true))
			.andExpect(jsonPath("$.publishLogin").value("a DIGIT login with a publishing role"));
	}

	/** A token like a DIGIT 3.0 login: issuer prefix + realm (or a full issuer), subject, realm roles, expiry. */
	private static String token(RSAKey key, String realmOrIssuer, String subject, List<String> roles, long secondsLeft)
			throws Exception {
		String issuer = realmOrIssuer.startsWith("http") ? realmOrIssuer : ISSUER_PREFIX + realmOrIssuer;
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject)
			.issueTime(Date.from(Instant.now().minusSeconds(Math.max(0, -secondsLeft) + 60)))
			.expirationTime(Date.from(Instant.now().plusSeconds(secondsLeft)))
			.claim("realm_access", Map.of("roles", roles))
			.build();
		SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
		jwt.sign(new RSASSASigner(key));
		return jwt.serialize();
	}

	private static RSAKey newKey(String id) {
		try {
			return new RSAKeyGenerator(2048).keyID(id).generate();
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** Serves the good key at /realms/{realm}/certs; the realm BROKEN answers 500, as a login server that is down. */
	private static HttpServer keyServer() {
		try {
			HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			s.createContext("/realms/", ex -> {
				boolean broken = ex.getRequestURI().getPath().contains("/BROKEN/");
				byte[] out = broken ? "down".getBytes(StandardCharsets.UTF_8)
						: new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
				ex.getResponseHeaders().add("Content-Type", "application/json");
				ex.sendResponseHeaders(broken ? 500 : 200, out.length);
				try (OutputStream os = ex.getResponseBody()) {
					os.write(out);
				}
			});
			s.start();
			return s;
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
