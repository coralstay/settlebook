// ---
// title: settlebook-api/test/ConcurrencyLabIntegrationTest
// description: '순수 HTTP REST 동시성 제어 4축 비교 실험실(EXP1·EXP2·EXP3 × A/B/C 실제 PostgreSQL 18 실행·키셋 무한 스크롤·역할 인가) 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-21'
// ---
// [왜] gRPC 없이 표준 HTTP REST만으로 EXP1(무잠금 쓰기 스큐 vs FOR UPDATE 외래 키 충돌 vs FOR NO KEY UPDATE 비충돌),
//   EXP2(무병합 증폭 vs 트랜잭션 내 외부 HTTP 락 점유 vs DB-IO 분리+Single-Flight),
//   EXP3(READ COMMITTED 찢어진 읽기 vs REPEATABLE READ 1계층 vs 2계층 외부 원천 3/3 탐지)이 실제 PostgreSQL 18에서
//   의도대로 대조되고 키셋 커서 무한 스크롤과 권한 경계를 지키는지 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18 + 내장 시뮬레이터 HTTP 서버 + Spring MockMvc로
//   ① 감사자(FINANCE_VIEWER) 이력 조회 200·실행 403, ② EXP1/EXP2/EXP3 COMPARE_ALL 실제 실행 및 A/B/C 4축 대조,
//   ③ GET /api/v1/experiments/concurrency-lab/runs 키셋 커서 중복 0건 페이지네이션을 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.ConcurrencyLabIntegrationTest
// [한계] 시뮬레이터는 별도 JVM 대신 테스트 프로세스 내장 HTTP 서버를 사용한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ConcurrencyLabIntegrationTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static HttpServer simServer;
	private static final ConcurrentHashMap<String, SimVoucher> simStore = new ConcurrentHashMap<>();
	private static final AtomicLong simPostCalls = new AtomicLong();
	private static final AtomicLong simGetProbes = new AtomicLong();
	private static final AtomicInteger simVoucherSeq = new AtomicInteger();
	private static final AtomicReference<SimChaos> simChaos = new AtomicReference<>(new SimChaos("NONE", -1, 0));

	@BeforeAll
	static void startEmbeddedSimulator() throws IOException {
		simServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		simServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

		simServer.createContext("/sim/chaos", exchange -> {
			try {
				if ("PUT".equalsIgnoreCase(exchange.getRequestMethod())) {
					JsonNode body = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
					simChaos.set(new SimChaos(
						body.path("erpFailureMode").asString("NONE"),
						body.path("failNextCount").asInt(-1),
						body.path("latencyMs").asInt(0)
					));
				}
				SimChaos cur = simChaos.get();
				byte[] resp = MAPPER.writeValueAsBytes(Map.of(
					"erpFailureMode", cur.mode(),
					"remainingFailures", cur.remaining(),
					"latencyMs", cur.latencyMs()
				));
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, resp.length);
				exchange.getResponseBody().write(resp);
			} finally {
				exchange.close();
			}
		});

		simServer.createContext("/erp/v1/vouchers/telemetry", exchange -> {
			try {
				byte[] resp = MAPPER.writeValueAsBytes(Map.of(
					"postCalls", simPostCalls.get(),
					"getProbes", simGetProbes.get()
				));
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, resp.length);
				exchange.getResponseBody().write(resp);
			} finally {
				exchange.close();
			}
		});

		simServer.createContext("/erp/v1/vouchers", exchange -> {
			try {
				String method = exchange.getRequestMethod();
				String path = exchange.getRequestURI().getPath();
				String query = exchange.getRequestURI().getQuery();

				if ("DELETE".equalsIgnoreCase(method)) {
					if (path.startsWith("/erp/v1/vouchers/")) {
						String voucherNo = path.substring("/erp/v1/vouchers/".length());
						simStore.entrySet().removeIf(e -> voucherNo.equals(e.getValue().externalVoucherNo()));
					} else {
						String tenantParam = extractParam(query, "tenantId");
						if (tenantParam != null) {
							simStore.entrySet().removeIf(e -> tenantParam.equals(e.getValue().tenantId()));
						} else {
							simStore.clear();
						}
					}
					exchange.sendResponseHeaders(204, -1);
					return;
				}

				if ("GET".equalsIgnoreCase(method)) {
					simGetProbes.incrementAndGet();
					String tenantParam = extractParam(query, "tenantId");
					String dateParam = extractParam(query, "businessDate");
					String idemParam = extractParam(query, "idempotencyKey");
					List<SimVoucher> matched = simStore.values().stream()
						.filter(v -> tenantParam == null || tenantParam.equals(v.tenantId()))
						.filter(v -> dateParam == null || dateParam.equals(v.businessDate()))
						.filter(v -> idemParam == null || idemParam.equals(v.idempotencyKey()))
						.toList();
					byte[] resp = MAPPER.writeValueAsBytes(Map.of("count", matched.size(), "vouchers", matched));
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(200, resp.length);
					exchange.getResponseBody().write(resp);
					return;
				}

				simPostCalls.incrementAndGet();
				SimChaos decision = evaluateChaos();
				if (decision.latencyMs() > 0) {
					Thread.sleep(decision.latencyMs());
				}
				if ("HTTP_503".equals(decision.mode())) {
					byte[] err = "{\"error\":\"HTTP_503\"}".getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(503, err.length);
					exchange.getResponseBody().write(err);
					return;
				}

				JsonNode req = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
				String tenantId = req.path("tenantId").asString();
				String idemKey = req.path("idempotencyKey").asString();
				String bizDate = req.path("businessDate").asString();
				String entryType = req.path("entryType").asString("ORIGINAL");
				long debitSum = 0L;
				for (JsonNode line : req.path("lines")) {
					if ("DEBIT".equals(line.path("entrySide").asString())) {
						debitSum += line.path("amountKrw").asLong();
					}
				}
				long finalDebitSum = debitSum;
				String storeKey = tenantId + "::" + idemKey;
				SimVoucher stored = simStore.computeIfAbsent(storeKey, k -> new SimVoucher(
					"CL-SIM-" + simVoucherSeq.incrementAndGet(),
					tenantId, idemKey, bizDate, entryType, finalDebitSum, Instant.now().toString()
				));

				if ("COMMIT_THEN_TIMEOUT".equals(decision.mode())) {
					byte[] err = "{\"error\":\"COMMIT_THEN_TIMEOUT\"}".getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(504, err.length);
					exchange.getResponseBody().write(err);
					return;
				}

				byte[] ok = MAPPER.writeValueAsBytes(Map.of(
					"externalVoucherNo", stored.externalVoucherNo(),
					"status", "POSTED",
					"totalAmountKrw", stored.totalAmountKrw(),
					"postedAt", stored.receivedAt()
				));
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, ok.length);
				exchange.getResponseBody().write(ok);
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
			} finally {
				exchange.close();
			}
		});

		simServer.start();
	}

	@AfterAll
	static void stopEmbeddedSimulator() {
		if (simServer != null) {
			simServer.stop(0);
		}
	}

	@DynamicPropertySource
	static void registerProperties(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + simServer.getAddress().getPort());
		registry.add("settlebook.experiment.enabled", () -> "true");
	}

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	private String adminToken;
	private String viewerToken;

	@BeforeEach
	void setUpUsers() throws Exception {
		simChaos.set(new SimChaos("NONE", -1, 0));
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		Instant now = Instant.now();
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "CLT_" + suf, "ConcurrencyLab Test " + suf, "ACTIVE", now, now));

		String adminEmail = "cl-admin-" + suf + "@settlebook.dev";
		String viewerEmail = "cl-viewer-" + suf + "@settlebook.dev";
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Secret!2026"), "TENANT_ADMIN", true, now, now
		));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("Secret!2026"), "FINANCE_VIEWER", true, now, now
		));

		adminToken = login(adminEmail, "Secret!2026");
		viewerToken = login(viewerEmail, "Secret!2026");
	}

	@Test
	void viewerCanReadHistoryButCannotRunExperimentsAndAdminRunsAllThreeRealPostgreSqlComparisons() throws Exception {
		// 1. Viewer can list keyset runs (200) but cannot execute (403)
		mockMvc.perform(get("/api/v1/experiments/concurrency-lab/runs")
				.header("Authorization", "Bearer " + viewerToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(3))
			.andExpect(jsonPath("$.totalCount").value(3));

		mockMvc.perform(post("/api/v1/experiments/concurrency-lab/run")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"experimentId\":\"EXP1\",\"variant\":\"COMPARE_ALL\"}"))
			.andExpect(status().isForbidden());

		// 2. EXP1: A (Write Skew FAIL) vs B (FOR UPDATE blocks FK FOR KEY SHARE) vs C (FOR NO KEY UPDATE non-blocking)
		JsonNode exp1 = runAndParse("EXP1", "COMPARE_ALL");
		assertThat(exp1.path("results")).hasSize(3);
		JsonNode e1a = exp1.path("results").get(0);
		JsonNode e1b = exp1.path("results").get(1);
		JsonNode e1c = exp1.path("results").get(2);
		assertThat(e1a.path("axes").path("consistencyPassed").asBoolean()).isFalse();
		assertThat(e1a.path("rawMetrics").path("actualRoyaltyKrw").asLong())
			.isLessThan(e1a.path("rawMetrics").path("expectedRoyaltyKrw").asLong());
		assertThat(e1b.path("axes").path("consistencyPassed").asBoolean()).isTrue();
		assertThat(e1b.path("rawMetrics").path("fkPassedWhileLocked").asString()).isEqualTo("0/3");
		assertThat(e1c.path("axes").path("consistencyPassed").asBoolean()).isTrue();
		assertThat(e1c.path("rawMetrics").path("fkPassedWhileLocked").asString()).isEqualTo("3/3");

		// 3. EXP2: A (POST 6x amplification FAIL) vs B (In-TX HTTP holds DB lock >= 45ms) vs C (Single-Flight POST 1 + 504 GET 1)
		JsonNode exp2 = runAndParse("EXP2", "COMPARE_ALL");
		assertThat(exp2.path("results")).hasSize(3);
		JsonNode e2a = exp2.path("results").get(0);
		JsonNode e2b = exp2.path("results").get(1);
		JsonNode e2c = exp2.path("results").get(2);
		assertThat(e2a.path("axes").path("consistencyPassed").asBoolean()).isFalse();
		assertThat(e2a.path("rawMetrics").path("erpPostCalls").asLong()).isEqualTo(6L);
		assertThat(e2b.path("rawMetrics").path("dbLockHoldMs").asLong()).isGreaterThanOrEqualTo(40L);
		assertThat(e2c.path("axes").path("consistencyPassed").asBoolean()).isTrue();
		assertThat(e2c.path("rawMetrics").path("erpPostCalls").asLong()).isEqualTo(1L);
		assertThat(e2c.path("rawMetrics").path("retry504GetProbes").asLong()).isGreaterThanOrEqualTo(1L);

		// 4. EXP3: A (READ COMMITTED real Torn Read) vs B (REPEATABLE READ 0 torn + 409 dup + 0/3 external) vs C (Tier-2 3/3 external)
		JsonNode exp3 = runAndParse("EXP3", "COMPARE_ALL");
		assertThat(exp3.path("results")).hasSize(3);
		JsonNode e3a = exp3.path("results").get(0);
		JsonNode e3b = exp3.path("results").get(1);
		JsonNode e3c = exp3.path("results").get(2);
		assertThat(e3a.path("axes").path("consistencyPassed").asBoolean()).isFalse();
		assertThat(e3a.path("rawMetrics").path("tornReadDiscrepancyKrw").asLong()).isEqualTo(-22_000L);
		assertThat(e3b.path("rawMetrics").path("tornReads").asString()).isEqualTo("0");
		assertThat(e3b.path("rawMetrics").path("duplicateRecon409").asString()).isEqualTo("1");
		assertThat(e3b.path("rawMetrics").path("externalBlindspotRecall").asString()).startsWith("0/3");
		assertThat(e3c.path("axes").path("consistencyPassed").asBoolean()).isTrue();
		assertThat(e3c.path("rawMetrics").path("externalBlindspotRecall").asString()).isEqualTo("3/3");

		// 5. Keyset cursor pagination across all accumulated runs (zero duplicates, strictly descending seq)
		Set<Long> seenSeqs = new HashSet<>();
		long cursor = 0L;
		long prevSeq = Long.MAX_VALUE;
		boolean hasNext = true;
		while (hasNext) {
			MvcResult res = mockMvc.perform(get("/api/v1/experiments/concurrency-lab/runs")
					.param("cursorSeq", String.valueOf(cursor))
					.param("limit", "2")
					.header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isOk())
				.andReturn();
			JsonNode page = MAPPER.readTree(res.getResponse().getContentAsString());
			for (JsonNode item : page.path("items")) {
				long seq = item.path("seq").asLong();
				assertThat(seenSeqs.add(seq)).isTrue();
				assertThat(seq).isLessThan(prevSeq);
				prevSeq = seq;
			}
			hasNext = page.path("hasNext").asBoolean();
			cursor = page.path("nextCursorSeq").asLong();
		}
		assertThat(seenSeqs.size()).isGreaterThanOrEqualTo(6);
	}

	private JsonNode runAndParse(String experimentId, String variant) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/experiments/concurrency-lab/run")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"experimentId\":\"" + experimentId + "\",\"variant\":\"" + variant + "\"}"))
			.andExpect(status().isOk())
			.andReturn();
		return MAPPER.readTree(res.getResponse().getContentAsString());
	}

	private String login(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
			.andExpect(status().isOk())
			.andReturn();
		return MAPPER.readTree(res.getResponse().getContentAsString()).path("accessToken").asString();
	}

	private static SimChaos evaluateChaos() {
		while (true) {
			SimChaos cur = simChaos.get();
			if ("NONE".equals(cur.mode())) {
				return cur;
			}
			if (cur.remaining() < 0) {
				return cur;
			}
			if (cur.remaining() == 0) {
				SimChaos reset = new SimChaos("NONE", -1, cur.latencyMs());
				if (simChaos.compareAndSet(cur, reset)) {
					return reset;
				}
				continue;
			}
			SimChaos next = cur.remaining() == 1
				? new SimChaos("NONE", -1, cur.latencyMs())
				: new SimChaos(cur.mode(), cur.remaining() - 1, cur.latencyMs());
			if (simChaos.compareAndSet(cur, next)) {
				return cur;
			}
		}
	}

	private static String extractParam(String query, String name) {
		if (query == null || query.isBlank()) {
			return null;
		}
		for (String pair : query.split("&")) {
			int idx = pair.indexOf('=');
			if (idx > 0 && name.equals(pair.substring(0, idx))) {
				return URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
			}
		}
		return null;
	}

	private record SimChaos(String mode, int remaining, int latencyMs) {
	}

	private record SimVoucher(
		String externalVoucherNo,
		String tenantId,
		String idempotencyKey,
		String businessDate,
		String entryType,
		long totalAmountKrw,
		String receivedAt
	) {
	}
}
