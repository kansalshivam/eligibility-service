package org.egov.eligibility;

import com.sun.net.httpserver.HttpServer;
import org.egov.eligibility.client.LnpLicenceLookup;
import org.egov.eligibility.client.RecordLookup;
import org.egov.eligibility.client.RecordLookup.Answer;
import org.egov.eligibility.client.RecordLookup.Caller;
import org.egov.eligibility.client.RoutingRecordLookup;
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

/** "Holds a valid licence of type X", asked of LnP's own licence search; a fake LnP answers in LnP's shape. */
class LnpLicenceLookupTest {

	private HttpServer server;

	@AfterEach
	void stop() {
		if (server != null) {
			server.stop(0);
		}
	}

	private String start(int status, String body, AtomicReference<String> seen) throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			if (seen != null) {
				seen.set(ex.getRequestMethod() + " " + ex.getRequestURI() + " tenant="
						+ ex.getRequestHeaders().getFirst("X-Tenant-ID") + " user="
						+ ex.getRequestHeaders().getFirst("X-User-Id") + " auth="
						+ ex.getRequestHeaders().getFirst("Authorization") + " length="
						+ ex.getRequestHeaders().getFirst("Content-Length") + " body="
						+ new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			}
			byte[] out = body.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(status, out.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(out);
			}
		});
		server.start();
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
	}

	private static final Caller CALLER = new Caller("DEMO", "citizen-1", "Bearer t");

	private static final LocalDate DAY = LocalDate.parse("2026-12-01");

	private static String cert(String number, String status, String from, String until) {
		return "{\"certificateNumber\":\"" + number + "\",\"status\":\"" + status + "\",\"validFrom\":"
				+ (from == null ? "null" : "\"" + from + "\"") + ",\"validUntil\":"
				+ (until == null ? "null" : "\"" + until + "\"") + "}";
	}

	private Answer ask(String responseBody, String number) throws Exception {
		String url = start(200, responseBody, null);
		return new LnpLicenceLookup(url, Duration.ofSeconds(2)).find(CALLER, "lnp:FERT_OPERATOR",
				Map.of("certificateNumber", number), DAY);
	}

	@Test
	void sendsLnpsOwnSearchContract() throws Exception {
		AtomicReference<String> seen = new AtomicReference<>();
		String url = start(200, "{\"certificates\":[" + cert("FO-1", "APPROVED", "2026-01-01", "2027-01-01") + "]}",
				seen);
		Answer a = new LnpLicenceLookup(url, Duration.ofSeconds(2)).find(CALLER, "lnp:FERT_OPERATOR",
				Map.of("certificateNumber", "FO-1"), DAY);
		assertThat(a).isEqualTo(Answer.FOUND);
		assertThat(seen.get()).startsWith("POST /license/certificate-types/FERT_OPERATOR/certificates/search")
			.contains("tenant=DEMO").contains("user=citizen-1").contains("auth=Bearer t")
			.contains("\"certificateNumber\":\"FO-1\"")
			.as("a fixed-length body, not chunked (some gateways refuse chunked requests)")
			.doesNotContain("length=null");
	}

	@Test
	void onlyApprovedAndInDateCounts() throws Exception {
		assertThat(ask("{\"certificates\":[" + cert("FO-1", "APPROVED", "2026-01-01", null) + "]}", "FO-1"))
			.as("no end date").isEqualTo(Answer.FOUND);
		stop();
		assertThat(ask("{\"certificates\":[" + cert("FO-1", "APPROVED", "2026-01-01", "2026-12-01") + "]}", "FO-1"))
			.as("last valid day").isEqualTo(Answer.FOUND);
		stop();
		assertThat(ask("{\"certificates\":[" + cert("FO-1", "APPROVED", "2025-01-01", "2026-11-30") + "]}", "FO-1"))
			.as("ended").isEqualTo(Answer.NOT_FOUND);
		stop();
		assertThat(ask("{\"certificates\":[" + cert("FO-1", "APPROVED", "2027-01-01", null) + "]}", "FO-1"))
			.as("not started").isEqualTo(Answer.NOT_FOUND);
		for (String s : new String[] { "EXPIRED", "SUSPENDED", "REVOKED", "RENEWED", "IN_PROGRESS" }) {
			stop();
			assertThat(ask("{\"certificates\":[" + cert("FO-1", s, "2026-01-01", null) + "]}", "FO-1")).as(s)
				.isEqualTo(Answer.NOT_FOUND);
		}
		stop();
		assertThat(ask("{\"certificates\":[" + cert("FO-2", "APPROVED", "2026-01-01", null) + "]}", "FO-1"))
			.as("another number").isEqualTo(Answer.NOT_FOUND);
	}

	@Test
	void whatCannotBeReadIsUnavailable() throws Exception {
		String other = cert("FO-2", "APPROVED", null, null);
		for (String body : new String[] { "{}", "{\"certificates\":[" + cert("FO-1", "APPROVED", null, "31/12/2025") + "]}",
				"{\"certificates\":[" + String.join(",", java.util.Collections.nCopies(5, other)) + "]}" }) {
			assertThat(ask(body, "FO-1")).as(body).isEqualTo(Answer.UNAVAILABLE);
			stop();
		}
	}

	@Test
	void lnpErrorsAreUnavailable() throws Exception {
		String url = start(403, "{\"Errors\":[]}", null);
		assertThat(new LnpLicenceLookup(url, Duration.ofSeconds(2)).find(CALLER, "lnp:X",
				Map.of("certificateNumber", "A"), DAY)).isEqualTo(Answer.UNAVAILABLE);
	}

	@Test
	void routingSendsLicenceQuestionsToLnpAndTheRestToTheRegistry() {
		AtomicReference<String> where = new AtomicReference<>();
		RecordLookup registry = (c, s, m, d) -> {
			where.set("registry:" + s);
			return Answer.FOUND;
		};
		RecordLookup lnp = (c, s, m, d) -> {
			where.set("lnp:" + s);
			return Answer.FOUND;
		};
		RoutingRecordLookup r = new RoutingRecordLookup(registry, lnp);
		r.find(CALLER, "lnp:HEI_LICENCE", Map.of(), DAY);
		assertThat(where.get()).isEqualTo("lnp:lnp:HEI_LICENCE");
		r.find(CALLER, "transporter-registration", Map.of(), DAY);
		assertThat(where.get()).isEqualTo("registry:transporter-registration");
	}
}
