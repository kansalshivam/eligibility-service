package org.egov.eligibility;

import com.sun.net.httpserver.HttpServer;
import org.egov.eligibility.dto.Model.AppliesTo;
import org.egov.eligibility.dto.Model.Published;
import org.egov.eligibility.dto.Model.Rule;
import org.egov.eligibility.dto.Model.RuleKind;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.dto.Model.Text;
import org.egov.eligibility.exception.ApiException;
import org.egov.eligibility.repository.MdmsRuleSetStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

		var latest = store.byService("DEMO", "S", null).orElseThrow();
		assertThat(latest.version()).isEqualTo(2); // version 3 is inactive
		// A pinned version is used exactly, also when the rules are found by service.
		assertThat(store.byService("DEMO", "S", 1).orElseThrow().version()).isEqualTo(1);
		assertThat(store.byService("DEMO", "S", 9)).isEmpty();
		assertThat(store.byCode("DEMO", "X", 1).orElseThrow().rules().getFirst().id()).isEqualTo("A");
		assertThat(seen.get()).isEqualTo(
				"GET /mdms-v2/v2?schemaCode=Eligibility.RuleSet&limit=1000&offset=0 tenant=DEMO client=eligibility-service user=eligibility-service");
	}

	@Test
	void readsEveryPageUntilTheTotalIsReached() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			String offset = ex.getRequestURI().getQuery().replaceAll(".*offset=", "");
			byte[] out = ("{\"totalCount\":2,\"mdms\":[{\"isActive\":true,\"data\":{\"code\":\"PAGE" + offset
					+ "\",\"version\":1,\"rules\":[]}}]}").getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(200, out.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(out);
			}
		});
		server.start();
		MdmsRuleSetStore store = new MdmsRuleSetStore("http://127.0.0.1:" + server.getAddress().getPort(),
				Duration.ofSeconds(2), JsonMapper.builder().build(), "c", "u");
		assertThat(store.all("DEMO")).extracting("code").containsExactly("PAGE0", "PAGE1");
	}

	private static final String EXISTING = """
			{"totalCount":3,"mdms":[
			 {"isActive":true,"data":{"code":"P","version":1,"appliesTo":{"serviceCode":"S"},"rules":[]}},
			 {"isActive":false,"data":{"code":"P","version":4,"appliesTo":{"serviceCode":"S"},"rules":[]}},
			 {"isActive":true,"data":{"code":"OTHER","version":9,"appliesTo":{"serviceCode":"S"},"rules":[]}}]}""";

	private static final RuleSet NEW_RULES = new RuleSet("P", null, null, null, new AppliesTo("STUDIO", "S"),
			List.of(new Rule("A", RuleKind.PERSON, new Text(null, Map.of("en", "a")), null, null, null, null, null, null, null)),
			null);

	private static final Published BY = new Published("user-9", "WRITER", Instant.parse("2026-12-09T10:00:00Z"), null, "0.2.3");

	/** A fake mdms-v2 that answers reads with EXISTING and each write with the next status in the list. */
	private MdmsRuleSetStore storeAnswering(List<Integer> writeStatuses, List<String> writes, String duplicateBody) throws Exception {
		AtomicInteger n = new AtomicInteger();
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			byte[] out;
			int code = 200;
			if ("POST".equals(ex.getRequestMethod())) {
				writes.add(ex.getRequestHeaders().getFirst("X-Tenant-ID") + " | " + ex.getRequestHeaders().getFirst("X-User-ID")
						+ " | " + ex.getRequestHeaders().getFirst("Authorization") + " | "
						+ new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				code = writeStatuses.get(Math.min(n.getAndIncrement(), writeStatuses.size() - 1));
				if (code < 0) {
					ex.close(); // the connection drops before MDMS answers
					return;
				}
				out = (code == 200 ? "{}" : duplicateBody).getBytes(StandardCharsets.UTF_8);
			}
			else {
				out = EXISTING.getBytes(StandardCharsets.UTF_8);
			}
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(code, out.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(out);
			}
		});
		server.start();
		return new MdmsRuleSetStore("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(2),
				JsonMapper.builder().build(), "eligibility-service", "eligibility-service");
	}

	@Test
	void publishesTheNextVersionAsTheSignedInPublisherAndNeverReusesANumber() throws Exception {
		List<String> writes = new CopyOnWriteArrayList<>();
		MdmsRuleSetStore store = storeAnswering(List.of(200), writes, "");
		assertThat(store.canPublish()).isTrue();
		RuleSet saved = store.publish("ACCT1", NEW_RULES, BY, "Bearer t0ken");
		// Version 4 is inactive but still counts: the new one is 5, never a second 4.
		assertThat(saved.version()).isEqualTo(5);
		assertThat(saved.tenantId()).isEqualTo("ACCT1");
		assertThat(writes).hasSize(1);
		assertThat(writes.getFirst()).startsWith("ACCT1 | user-9 | Bearer t0ken | {\"Mdms\":[{\"tenantId\":\"ACCT1\",\"schemaCode\":\"Eligibility.RuleSet\"")
			.contains("\"version\":5", "\"published\":{\"by\":\"user-9\"", "\"isActive\":true");
	}

	@Test
	void aDuplicateFromSomeonePublishingAtTheSameTimeIsTriedOnceMoreThenRefused() throws Exception {
		List<String> writes = new CopyOnWriteArrayList<>();
		MdmsRuleSetStore once = storeAnswering(List.of(400, 200), writes, "{\"Errors\":[{\"code\":\"DUPLICATE_RECORD\"}]}");
		assertThat(once.publish("ACCT1", NEW_RULES, BY, null).version()).isEqualTo(5);
		assertThat(writes).hasSize(2);
		server.stop(0);
		writes.clear();
		MdmsRuleSetStore twice = storeAnswering(List.of(409), writes, "{}");
		assertThatThrownBy(() -> twice.publish("ACCT1", NEW_RULES, BY, null))
			.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ELIGIBILITY_PUBLISH_CONFLICT"));
		assertThat(writes).hasSize(2);
	}

	@Test
	void aRefusalOrAnUnreachableMdmsIsNeverReportedAsSaved() throws Exception {
		List<String> writes = new CopyOnWriteArrayList<>();
		MdmsRuleSetStore refusing = storeAnswering(List.of(403), writes, "{}");
		assertThatThrownBy(() -> refusing.publish("ACCT1", NEW_RULES, BY, null))
			.isInstanceOfSatisfying(ApiException.class, e -> {
				assertThat(e.status()).isEqualTo(503);
				assertThat(e.code()).isEqualTo("ELIGIBILITY_PUBLISH_FAILED");
				assertThat(e.getMessage()).contains("403", "Nothing was saved");
			});
		server.stop(0);
		MdmsRuleSetStore gone = new MdmsRuleSetStore("http://127.0.0.1:1", Duration.ofMillis(300), JsonMapper.builder().build(), "c", "u");
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // so stop() has a server to stop
		assertThatThrownBy(() -> gone.publish("ACCT1", NEW_RULES, BY, null))
			.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("ELIGIBILITY_RULES_UNAVAILABLE"));
		assertThatThrownBy(() -> refusing.publish("../x", NEW_RULES, BY, null)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aWriteCutOffBeforeMdmsAnswersSaysItMayOrMayNotBeSaved() throws Exception {
		MdmsRuleSetStore dropping = storeAnswering(List.of(-1), new CopyOnWriteArrayList<>(), "");
		assertThatThrownBy(() -> dropping.publish("ACCT1", NEW_RULES, BY, null))
			.isInstanceOfSatisfying(ApiException.class, e -> {
				assertThat(e.code()).isEqualTo("ELIGIBILITY_PUBLISH_FAILED");
				assertThat(e.getMessage()).contains("may or may not");
			});
	}
}
