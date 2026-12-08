package org.egov.eligibility;

import com.sun.net.httpserver.HttpServer;
import org.egov.eligibility.client.DigitRegistryLookup;
import org.egov.eligibility.client.RecordLookup.Answer;
import org.egov.eligibility.client.RecordLookup.Caller;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The real DIGIT 3.0 Registry client against a small fake registry: request shape, answers and failures. */
class DigitRegistryLookupTest {

	private HttpServer server;

	@AfterEach
	void stop() {
		if (server != null) {
			server.stop(0);
		}
	}

	private String start(int status, String body, long delayMs, AtomicReference<String> seen) throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			if (seen != null) {
				seen.set(ex.getRequestMethod() + " " + ex.getRequestURI() + " tenant="
						+ ex.getRequestHeaders().getFirst("X-Tenant-ID") + " user="
						+ ex.getRequestHeaders().getFirst("X-User-ID") + " auth="
						+ ex.getRequestHeaders().getFirst("Authorization") + " body="
						+ new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			}
			try {
				Thread.sleep(delayMs);
			}
			catch (InterruptedException ignored) {
			}
			byte[] out = body.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(status, out.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(out);
			}
		});
		server.start();
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	private static final Caller CALLER = new Caller("DEMO", "user-7", "Bearer test-token");

	@Test
	void sendsTheRegistryContractAndReadsAnActiveRecord() throws Exception {
		AtomicReference<String> seen = new AtomicReference<>();
		String url = start(200, """
				{"data":[{"id":"x","registryId":"R1","isActive":true,"effectiveFrom":"2026-01-01T00:00:00Z",
				 "data":{"registrationNo":"MZ-TR-0001"}}]}""", 0, seen);
		Answer a = new DigitRegistryLookup(url, Duration.ofSeconds(2)).find(CALLER, "transporter-registration",
				Map.of("registrationNo", "MZ-TR-0001"), LocalDate.parse("2026-12-01"));
		assertThat(a).isEqualTo(Answer.FOUND);
		assertThat(seen.get()).startsWith("POST /registry/v3/transporter-registration/data/_search")
			.contains("tenant=DEMO").contains("user=user-7").contains("auth=Bearer test-token")
			.contains("\"filters\":{\"registrationNo\":\"MZ-TR-0001\"}");
	}

	@Test
	void recordNotYetEffectiveOrEndedIsNotFound() throws Exception {
		String url = start(200, """
				{"data":[{"isActive":true,"effectiveFrom":"2027-01-01T00:00:00Z","data":{"registrationNo":"A"}},
				         {"isActive":true,"effectiveFrom":"2025-01-01T00:00:00Z","effectiveTo":"2026-06-01T00:00:00Z","data":{"registrationNo":"A"}}]}""",
				0, null);
		Answer a = new DigitRegistryLookup(url, Duration.ofSeconds(2)).find(CALLER, "s",
				Map.of("registrationNo", "A"), LocalDate.parse("2026-12-01"));
		assertThat(a).isEqualTo(Answer.NOT_FOUND);
	}

	@Test
	void whatCannotBeReadIsUnavailableNeverAYesOrNo() throws Exception {
		String full = "{\"data\":[" + "{\"data\":{\"k\":\"other\"}},".repeat(19) + "{\"data\":{\"k\":\"other\"}}]}";
		for (String body : new String[] { "{\"data\":[{\"effectiveTo\":\"soon\",\"data\":{\"k\":\"v\"}}]}", "{}",
				"{\"data\":{}}", full }) {
			String url = start(200, body, 0, null);
			assertThat(new DigitRegistryLookup(url, Duration.ofSeconds(2)).find(CALLER, "s", Map.of("k", "v"),
					LocalDate.parse("2026-12-01"))).as(body).isEqualTo(Answer.UNAVAILABLE);
			stop();
		}
		String ended = start(200, "{\"data\":[{\"effectiveTo\":\"2026-06-01T00:00:00\",\"data\":{\"k\":\"v\"}}]}", 0, null);
		assertThat(new DigitRegistryLookup(ended, Duration.ofSeconds(2)).find(CALLER, "s", Map.of("k", "v"),
				LocalDate.parse("2026-12-01"))).as("end date without a time zone").isEqualTo(Answer.NOT_FOUND);
	}

	@Test
	void emptyResultIsNotFound() throws Exception {
		String url = start(200, "{\"data\":[]}", 0, null);
		assertThat(new DigitRegistryLookup(url, Duration.ofSeconds(2)).find(CALLER, "s", Map.of("k", "v"), null))
			.isEqualTo(Answer.NOT_FOUND);
	}

	@Test
	void errorsAndTimeoutsAreUnavailableNeverAYesOrNo() throws Exception {
		String url = start(403, "{\"Errors\":[{\"code\":\"FORBIDDEN\"}]}", 0, null);
		assertThat(new DigitRegistryLookup(url, Duration.ofSeconds(2)).find(CALLER, "s", Map.of("k", "v"), null))
			.isEqualTo(Answer.UNAVAILABLE);
		stop();
		String slow = start(200, "{\"data\":[]}", 1500, null);
		assertThat(new DigitRegistryLookup(slow, Duration.ofMillis(300)).find(CALLER, "s", Map.of("k", "v"), null))
			.isEqualTo(Answer.UNAVAILABLE);
		assertThat(new DigitRegistryLookup("http://127.0.0.1:1", Duration.ofMillis(300)).find(CALLER, "s",
				Map.of("k", "v"), null)).isEqualTo(Answer.UNAVAILABLE);
	}
}
