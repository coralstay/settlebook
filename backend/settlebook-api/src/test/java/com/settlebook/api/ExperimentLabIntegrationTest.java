// ---
// title: settlebook-api/test/ExperimentLabIntegrationTest
// description: '실험 리포트 조회·역할 기반 접근 제어·7개 라이브 시나리오(C1~R4·ALL) 실행 및 테넌트 격리 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 웹 콘솔에서 호출하는 GET /api/v1/experiments/report와 POST /api/v1/experiments/run이
//   실제 PostgreSQL 18 + 외부 시뮬레이터 HTTP 프로토콜 위에서 7개 시나리오 모두 의도대로 통과하고
//   운영 테넌트 격리와 역할 기반 접근 제어(FINANCE_VIEWER 403 차단)를 지키는지 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18 + Spring MockMvc + 내장 external-simulator 호환 HTTP 서버로
//   ① 리포트 정본 조회(관리자·감사자), ② 감사자 실행 403 차단, ③ C1~C3·R1~R4 개별 실행 및 ALL 일괄 실행,
//   ④ 카오스 상태 복원·임시 전표 정리·기존 ACTIVE 테넌트 무오염을 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.ExperimentLabIntegrationTest
// [한계] 실제 별도 JVM의 external-simulator 프로세스 대신 동일 프로토콜의 로컬 HTTP 서버를 사용한다.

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
import java.util.List;
import java.util.Map;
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
class ExperimentLabIntegrationTest {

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
					String mode = body.path("erpFailureMode").asString("NONE");
					int failNext = body.path("failNextCount").asInt(-1);
					int latency = body.path("latencyMs").asInt(0);
					simChaos.set(new SimChaos(mode, failNext, latency));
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
					byte[] err = "{\"error\":\"ERP_UNAVAILABLE\"}".getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(503, err.length);
					exchange.getResponseBody().write(err);
					return;
				}

				JsonNode node = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
				String tenantId = node.get("tenantId").asString();
				String idemKey = node.get("idempotencyKey").asString();
				String bizDate = node.get("businessDate").asString();
				String entryType = node.get("entryType").asString();
				long debit = 0L;
				for (JsonNode line : node.get("lines")) {
					if ("DEBIT".equals(line.get("entrySide").asString())) {
						debit += line.get("amountKrw").asLong();
					}
				}
				long totalAmount = debit;
				SimVoucher stored = simStore.computeIfAbsent(tenantId + ":" + idemKey, k -> new SimVoucher(
					"ERP-LAB-" + String.format("%06d", simVoucherSeq.incrementAndGet()),
					tenantId, idemKey, bizDate, entryType, totalAmount, Instant.now().toString()
				));
				if ("COMMIT_THEN_TIMEOUT".equals(decision.mode())) {
					byte[] err = "{\"error\":\"ERP_COMMIT_THEN_TIMEOUT\"}".getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(504, err.length);
					exchange.getResponseBody().write(err);
					return;
				}
				byte[] resp = MAPPER.writeValueAsBytes(Map.of(
					"externalVoucherNo", stored.externalVoucherNo(),
					"status", "POSTED",
					"totalAmountKrw", stored.totalAmountKrw(),
					"postedAt", stored.postedAt()
				));
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, resp.length);
				exchange.getResponseBody().write(resp);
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
	static void registerSimBaseUrl(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + simServer.getAddress().getPort());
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
	void setupUsers() throws Exception {
		simChaos.set(new SimChaos("NONE", -1, 0));
		simStore.clear();

		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		Instant now = Instant.now();
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "LAB_" + suf, "Lab Brand " + suf, "ACTIVE", now, now));
		String adminEmail = "lab-admin-" + suf + "@settlebook.dev";
		String viewerEmail = "lab-viewer-" + suf + "@settlebook.dev";
		userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Settlebook!2026"), "TENANT_ADMIN", true, now, now));
		userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("Settlebook!2026"), "FINANCE_VIEWER", true, now, now));

		adminToken = loginAndExtractToken(adminEmail);
		viewerToken = loginAndExtractToken(viewerEmail);
	}

	@Test
	void reportEndpointReturnsCanonicalBeforeAfterMetricsLimitsAndCommandsForBothRoles() throws Exception {
		// FINANCE_VIEWER can read report
		mockMvc.perform(get("/api/v1/experiments/report").header("Authorization", "Bearer " + viewerToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.scenarios.length()").value(7))
			.andExpect(jsonPath("$.architecturalLimits.length()").value(5))
			.andExpect(jsonPath("$.reproducibleCommands.length()").value(4))
			.andExpect(jsonPath("$.scenarios[1].id").value("C2"))
			.andExpect(jsonPath("$.scenarios[1].metrics[0].baselineValue").value("8"))
			.andExpect(jsonPath("$.scenarios[1].metrics[0].afterValue").value("1"));

		// FINANCE_VIEWER is blocked from running live experiments
		mockMvc.perform(post("/api/v1/experiments/run")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"scenario\":\"C2\"}"))
			.andExpect(status().isForbidden());
	}

	@Test
	void adminCanExecuteEveryIndividualScenarioAndFullSuiteWithRealMetricsAndZeroPollution() throws Exception {
		// Seed a sentinel voucher in simulator for another tenant to ensure cleanup never clears unrelated tenants
		String sentinelTenant = UUID.randomUUID().toString();
		simStore.put(sentinelTenant + ":SENTINEL", new SimVoucher("ERP-SENTINEL", sentinelTenant, "SENTINEL", "2026-12-17", "ORIGINAL", 10000L, Instant.now().toString()));

		// Run ALL 7 scenarios live through HTTP POST /api/v1/experiments/run
		MvcResult allResult = mockMvc.perform(post("/api/v1/experiments/run")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"scenario\":\"ALL\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.scenario").value("ALL"))
			.andExpect(jsonPath("$.allPassed").value(true))
			.andExpect(jsonPath("$.results.length()").value(7))
			.andReturn();

		JsonNode root = MAPPER.readTree(allResult.getResponse().getContentAsString());
		Map<String, JsonNode> byId = new java.util.HashMap<>();
		for (JsonNode item : root.get("results")) {
			assertThat(item.get("passed").asBoolean()).as("Scenario " + item.get("id").asString()).isTrue();
			byId.put(item.get("id").asString(), item);
		}

		// Verify real measured invariants on each scenario
		assertThat(byId.get("C1").path("measuredMetrics").path("tiered.royaltyFeeKrw").asLong()).isEqualTo(4400L);
		assertThat(byId.get("C2").path("measuredMetrics").path("erpPostCallsOnSuccess").asLong()).isEqualTo(1L);
		assertThat(byId.get("C2").path("measuredMetrics").path("erpPostCallsOn503").asLong()).isEqualTo(1L);
		assertThat(byId.get("C2").path("measuredMetrics").path("circuitBreakerStateAfterSingleVoucher").asString()).isEqualTo("CLOSED");
		assertThat(byId.get("C3").path("measuredMetrics").path("tornReads").asInt()).isZero();
		assertThat(byId.get("C3").path("measuredMetrics").path("falsePositiveMismatchedOnFreshPending").asInt()).isZero();
		assertThat(byId.get("R1").path("measuredMetrics").path("detectedByInternalTier1").asBoolean()).isFalse();
		assertThat(byId.get("R1").path("measuredMetrics").path("detectedByTier2External").asBoolean()).isTrue();
		assertThat(byId.get("R2").path("measuredMetrics").path("missingInErpCount").asInt()).isEqualTo(1);
		assertThat(byId.get("R2").path("measuredMetrics").path("orphanInErpCount").asInt()).isEqualTo(1);
		assertThat(byId.get("R3").path("measuredMetrics").path("missingOrdersCount").asInt()).isEqualTo(1);
		assertThat(byId.get("R3").path("measuredMetrics").path("extraOrdersCount").asInt()).isEqualTo(1);
		assertThat(byId.get("R4").path("measuredMetrics").path("totalErpGetProbes").asLong()).isEqualTo(1L);
		assertThat(byId.get("R4").path("measuredMetrics").path("totalErpPostCalls").asLong()).isEqualTo(1L);

		// Chaos restored and unrelated sentinel voucher untouched, while ephemeral tenant vouchers cleaned up
		assertThat(simChaos.get().mode()).isEqualTo("NONE");
		assertThat(simStore).containsOnlyKeys(sentinelTenant + ":SENTINEL");

		// Invalid scenario returns 400 Bad Request
		mockMvc.perform(post("/api/v1/experiments/run")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"scenario\":\"UNKNOWN\"}"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void liveExecutionFailsClosedWhenExperimentEnabledIsFalseForProductionSafety() {
		var disabledService = new com.settlebook.api.experiment.ExperimentLabService(
			tenantRepository, null, null, null, null, null, null, null, null, null, null, java.time.Clock.systemUTC(), false
		);
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> disabledService.runScenario("C2"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("settlebook.experiment.enabled=false");
	}

	private String loginAndExtractToken(String email) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\",\"password\":\"Settlebook!2026\"}"))
			.andExpect(status().isOk())
			.andReturn();
		return MAPPER.readTree(res.getResponse().getContentAsString()).get("accessToken").asString();
	}

	private static SimChaos evaluateChaos() {
		while (true) {
			SimChaos cur = simChaos.get();
			if ("NONE".equals(cur.mode()) || cur.remaining() < 0) {
				return cur;
			}
			if (cur.remaining() == 0) {
				SimChaos next = new SimChaos("NONE", 0, cur.latencyMs());
				if (simChaos.compareAndSet(cur, next)) {
					return new SimChaos("NONE", 0, cur.latencyMs());
				}
				continue;
			}
			int rem = cur.remaining() - 1;
			SimChaos next = new SimChaos(rem == 0 ? "NONE" : cur.mode(), rem, cur.latencyMs());
			if (simChaos.compareAndSet(cur, next)) {
				return cur;
			}
		}
	}

	private static String extractParam(String query, String key) {
		if (query == null || query.isBlank()) {
			return null;
		}
		for (String part : query.split("&")) {
			String[] kv = part.split("=", 2);
			if (kv.length == 2 && key.equals(kv[0])) {
				return URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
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
		String postedAt
	) {
	}
}
