package org.egov.eligibility;

import com.sun.net.httpserver.HttpServer;
import org.egov.eligibility.store.MdmsRuleSetStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The MDMS store against a fake mdms-v2 that answers in the live shape ({"mdms":[...]}). */
class MdmsRuleSetStoreTest {

	private HttpServer server;

	@AfterEach
	void stop() {
		server.stop(0);
	}

	@Test
	void readsActiveRuleSetsWithTheLiveContractAndPicksTheHighestVersion() throws Exception {
		AtomicReference<String> seen = new AtomicReference<>();
		String body = """
				{"mdms":[
				 {"id":"1","schemaCode":"Eligibility.RuleSet","isActive":true,
				  "data":{"code":"X","version":1,"appliesTo":{"serviceCode":"S"},"rules":[{"id":"A","kind":"PERSON","label":{"text":{"en":"a"}}}]}},
				 {"id":"2","schemaCode":"Eligibility.RuleSet","isActive":true,
				  "data":{"code":"X","version":2,"appliesTo":{"serviceCode":"S"},"rules":[{"id":"B","kind":"PERSON","label":{"text":{"en":"b"}}}]}},
				 {"id":"3","schemaCode":"Eligibility.RuleSet","isActive":false,
				  "data":{"code":"X","version":3,"appliesTo":{"serviceCode":"S"},"rules":[{"id":"C","kind":"PERSON","label":{"text":{"en":"c"}}}]}}
				]}""";
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			seen.set(ex.getRequestMethod() + " " + ex.getRequestURI() + " tenant="
					+ ex.getRequestHeaders().getFirst("X-Tenant-ID") + " client="
					+ ex.getRequestHeaders().getFirst("X-Client-ID") + " user="
					+ ex.getRequestHeaders().getFirst("X-User-ID"));
			byte[] out = body.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(200, out.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(out);
			}
		});
		server.start();
		String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/"; // trailing slash, as in the cluster
		MdmsRuleSetStore store = new MdmsRuleSetStore(base, Duration.ofSeconds(2), JsonMapper.builder().build(),
				"eligibility-service", "eligibility-service");

		var latest = store.byService("SKMZ1", "S").orElseThrow();
		assertThat(latest.version()).isEqualTo(2); // version 3 is inactive
		assertThat(store.byCode("SKMZ1", "X", 1).orElseThrow().rules().getFirst().id()).isEqualTo("A");
		assertThat(seen.get()).isEqualTo(
				"GET /mdms-v2/v2?schemaCode=Eligibility.RuleSet tenant=SKMZ1 client=eligibility-service user=eligibility-service");
	}
}
