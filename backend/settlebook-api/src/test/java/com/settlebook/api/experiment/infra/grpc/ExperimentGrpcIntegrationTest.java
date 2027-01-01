// ---
// title: settlebook-api/test/ExperimentGrpcIntegrationTest
// description: 'Netty gRPC 서버의 Protocol Buffers 스트리밍(JVM·로컬 CLI)·RS256 JWT 인증·키셋 무한 스크롤 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2027-01-01'
// ---
// [왜] 단일 .proto 계약으로 생성된 Protocol Buffers 메시지와 실제 Netty gRPC HTTP/2 서버가
//   인증·권한(UNAUTHENTICATED/PERMISSION_DENIED), JVM·CLI 듀얼 실시간 스트리밍, 키셋 커서 무한 스크롤을
//   누락·중복 없이 수행하는지 실제 PostgreSQL 18과 로컬 프로세스 실행으로 검증해야 한다.
// [동작] 임시 포트(0)로 임베디드 Netty gRPC 서버를 기동하고 ManagedChannel + ClientCalls로
//   ① 무토큰 UNAUTHENTICATED·감사자 PERMISSION_DENIED 차단, ② JVM C2/R4 실시간 이벤트 스트리밍,
//   ③ 화이트리스트 CLI(CLI_EXP_REPORT_CHECK·CLI_EXP_COMPARE) 실제 표준출력 스트리밍 및 비허용 명령 차단,
//   ④ cursorSeq 키셋 무한 스크롤 전 페이지 순회(중복 0건·신규 실행 상단 반영)를 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.experiment.infra.grpc.ExperimentGrpcIntegrationTest
// [한계] Node.js @grpc/grpc-js 브리지 계층 테스트는 frontend/src/lib/grpc/experiment-client.test.ts가 별도로 검증한다.

package com.settlebook.api.experiment.infra.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.proto.experiment.EventKind;
import com.settlebook.api.proto.experiment.ExecutionEngine;
import com.settlebook.api.proto.experiment.ExperimentRunRecord;
import com.settlebook.api.proto.experiment.ExperimentStreamEvent;
import com.settlebook.api.proto.experiment.ListExperimentRunsRequest;
import com.settlebook.api.proto.experiment.ListExperimentRunsResponse;
import com.settlebook.api.proto.experiment.StreamExperimentRequest;
import com.settlebook.api.security.application.AccessTokenPrincipalVerifier;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.sun.net.httpserver.HttpServer;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLTransientConnectionException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
	"settlebook.grpc.enabled=true",
	"settlebook.grpc.port=0",
	"settlebook.experiment.cli-enabled=true"
})
class ExperimentGrpcIntegrationTest {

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
					"ERP-GRPC-" + String.format("%06d", simVoucherSeq.incrementAndGet()),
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
	private ExperimentGrpcServerLifecycle grpcServer;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RefreshTokenRepository refreshTokenRepository;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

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
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "GRPC_" + suf, "gRPC Brand " + suf, "ACTIVE", now, now));
		String adminEmail = "grpc-admin-" + suf + "@settlebook.dev";
		String viewerEmail = "grpc-viewer-" + suf + "@settlebook.dev";
		userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Settlebook!2026"), "TENANT_ADMIN", true, now, now));
		userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("Settlebook!2026"), "FINANCE_VIEWER", true, now, now));

		adminToken = loginAndExtractToken(adminEmail);
		viewerToken = loginAndExtractToken(viewerEmail);
	}

	@Test
	void grpcServerEnforcesJwtAuthStreamsJvmAndWhitelistedCliAndPaginatesWithKeysetCursor() throws Exception {
		assertThat(grpcServer.isRunning()).isTrue();
		int port = grpcServer.actualPort();
		assertThat(port).isGreaterThan(0);

		ManagedChannel rawChannel = NettyChannelBuilder.forAddress("127.0.0.1", port).usePlaintext().build();
		try {
			// 1. Unauthenticated call is rejected with UNAUTHENTICATED
			assertThatThrownBy(() -> ClientCalls.blockingUnaryCall(
				rawChannel,
				ExperimentLabGrpcDescriptor.LIST_EXPERIMENT_RUNS,
				CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS),
				ListExperimentRunsRequest.newBuilder().setLimit(3).build()
			)).isInstanceOf(StatusRuntimeException.class)
				.extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
				.isEqualTo(Status.Code.UNAUTHENTICATED);

			Channel viewerChannel = withBearerToken(rawChannel, viewerToken);
			Channel adminChannel = withBearerToken(rawChannel, adminToken);

			// 2. FINANCE_VIEWER can read keyset history, but streaming execution is rejected with PERMISSION_DENIED
			ListExperimentRunsResponse viewerPage = ClientCalls.blockingUnaryCall(
				viewerChannel,
				ExperimentLabGrpcDescriptor.LIST_EXPERIMENT_RUNS,
				CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS),
				ListExperimentRunsRequest.newBuilder().setLimit(3).build()
			);
			assertThat(viewerPage.getItemsCount()).isEqualTo(3);
			assertThat(viewerPage.getHasNext()).isTrue();

			assertThatThrownBy(() -> {
				Iterator<ExperimentStreamEvent> it = ClientCalls.blockingServerStreamingCall(
					viewerChannel,
					ExperimentLabGrpcDescriptor.STREAM_EXPERIMENT_RUN,
					CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS),
					StreamExperimentRequest.newBuilder()
						.setScenario("C2")
						.setEngine(ExecutionEngine.IN_PROCESS_JVM)
						.build()
				);
				while (it.hasNext()) {
					it.next();
				}
			}).isInstanceOf(StatusRuntimeException.class)
				.extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
				.isEqualTo(Status.Code.PERMISSION_DENIED);

			// 3. Admin streams IN_PROCESS_JVM scenario C2 and receives ordered Protocol Buffers events
			List<ExperimentStreamEvent> jvmEvents = collectStream(
				adminChannel,
				StreamExperimentRequest.newBuilder()
					.setScenario("C2")
					.setEngine(ExecutionEngine.IN_PROCESS_JVM)
					.build()
			);
			assertThat(jvmEvents).isNotEmpty();
			assertThat(jvmEvents.get(0).getKind()).isEqualTo(EventKind.RUN_STARTED);
			assertThat(jvmEvents.get(jvmEvents.size() - 1).getKind()).isEqualTo(EventKind.RUN_COMPLETED);
			assertThat(jvmEvents.get(jvmEvents.size() - 1).getPassed()).isTrue();
			assertThat(jvmEvents.get(jvmEvents.size() - 1).getMeasuredMetricsMap())
				.containsEntry("erpPostCallsOnSuccess", "1")
				.containsEntry("circuitBreakerStateAfterSingleVoucher", "CLOSED");

			// 4. Admin streams whitelisted LOCAL_CLI_COMMAND (CLI_EXP_REPORT_CHECK) and receives real stdout lines
			List<ExperimentStreamEvent> cliEvents = collectStream(
				adminChannel,
				StreamExperimentRequest.newBuilder()
					.setEngine(ExecutionEngine.LOCAL_CLI_COMMAND)
					.setCliCommandId("CLI_EXP_REPORT_CHECK")
					.build()
			);
			assertThat(cliEvents.get(0).getKind()).isEqualTo(EventKind.RUN_STARTED);
			assertThat(cliEvents).anyMatch(e -> e.getKind() == EventKind.LOG_LINE && e.getMessage().contains("PASS"));
			assertThat(cliEvents.get(cliEvents.size() - 1).getKind()).isEqualTo(EventKind.RUN_COMPLETED);
			assertThat(cliEvents.get(cliEvents.size() - 1).getPassed()).isTrue();

			// 5. Arbitrary / non-whitelisted CLI command is rejected with INVALID_ARGUMENT (blocks command injection)
			assertThatThrownBy(() -> collectStream(
				adminChannel,
				StreamExperimentRequest.newBuilder()
					.setEngine(ExecutionEngine.LOCAL_CLI_COMMAND)
					.setCliCommandId("rm -rf /")
					.build()
			)).isInstanceOf(StatusRuntimeException.class)
				.extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
				.isEqualTo(Status.Code.INVALID_ARGUMENT);

			// 6. Keyset cursor pagination walks every stored run strictly descending with zero duplicates
			long cursor = 0L;
			Set<Long> seenSeqs = new HashSet<>();
			List<ExperimentRunRecord> allWalked = new ArrayList<>();
			for (int guard = 0; guard < 20; guard++) {
				ListExperimentRunsResponse page = ClientCalls.blockingUnaryCall(
					adminChannel,
					ExperimentLabGrpcDescriptor.LIST_EXPERIMENT_RUNS,
					CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS),
					ListExperimentRunsRequest.newBuilder().setCursorSeq(cursor).setLimit(3).build()
				);
				for (ExperimentRunRecord rec : page.getItemsList()) {
					assertThat(seenSeqs.add(rec.getSeq())).as("Duplicate seq " + rec.getSeq()).isTrue();
					if (!allWalked.isEmpty()) {
						assertThat(rec.getSeq()).isLessThan(allWalked.get(allWalked.size() - 1).getSeq());
					}
					allWalked.add(rec);
				}
				if (!page.getHasNext()) {
					break;
				}
				cursor = page.getNextCursorSeq();
				assertThat(cursor).isGreaterThan(0L);
			}
			// 7 seeded canonical runs + 1 live JVM C2 run + 1 live CLI report-check run >= 9
			assertThat(allWalked.size()).isGreaterThanOrEqualTo(9);
			assertThat(allWalked.get(0).getEngine()).isEqualTo(ExecutionEngine.LOCAL_CLI_COMMAND);
			assertThat(allWalked.get(0).getCliCommandId()).isEqualTo("CLI_EXP_REPORT_CHECK");
		} finally {
			rawChannel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
		}
	}

	@Test
	void grpcInterceptorImmediatelyRejectsRevokedSessionDeactivatedUserAndChangedPassword() throws Exception {
		UUID tenantId = UUID.randomUUID();
		String tenantSuffix = tenantId.toString().substring(0, 8);
		Instant now = Instant.now();
		tenantRepository.saveAndFlush(
			new TenantEntity(tenantId, "GRPC_REV_" + tenantSuffix, "gRPC Revocation " + tenantSuffix, "ACTIVE", now, now)
		);

		UUID sessionRevokeUserId = UUID.randomUUID();
		UUID deactivatedUserId = UUID.randomUUID();
		UUID passwordChangeUserId = UUID.randomUUID();
		String sessionRevokeEmail = "grpc-sess-" + tenantSuffix + "@settlebook.dev";
		String deactivatedEmail = "grpc-off-" + tenantSuffix + "@settlebook.dev";
		String passwordChangeEmail = "grpc-pwd-" + tenantSuffix + "@settlebook.dev";
		String encodedPassword = passwordEncoder.encode("Settlebook!2026");

		userRepository.saveAndFlush(
			new UserEntity(sessionRevokeUserId, tenantId, sessionRevokeEmail, encodedPassword, "FINANCE_VIEWER", true, now, now)
		);
		userRepository.saveAndFlush(
			new UserEntity(deactivatedUserId, tenantId, deactivatedEmail, encodedPassword, "FINANCE_VIEWER", true, now, now)
		);
		userRepository.saveAndFlush(
			new UserEntity(passwordChangeUserId, tenantId, passwordChangeEmail, encodedPassword, "FINANCE_VIEWER", true, now, now)
		);

		String sessionRevokeToken = loginAndExtractToken(sessionRevokeEmail);
		String deactivatedToken = loginAndExtractToken(deactivatedEmail);
		String passwordChangeToken = loginAndExtractToken(passwordChangeEmail);

		ManagedChannel rawChannel = NettyChannelBuilder.forAddress("127.0.0.1", grpcServer.actualPort())
			.usePlaintext()
			.build();
		try {
			Channel sessionChannel = withBearerToken(rawChannel, sessionRevokeToken);
			Channel deactivatedChannel = withBearerToken(rawChannel, deactivatedToken);
			Channel passwordChannel = withBearerToken(rawChannel, passwordChangeToken);

			// Baseline: all three valid tokens succeed before revocation events
			assertThat(listRunsWithToken(sessionChannel).getItemsCount()).isGreaterThan(0);
			assertThat(listRunsWithToken(deactivatedChannel).getItemsCount()).isGreaterThan(0);
			assertThat(listRunsWithToken(passwordChannel).getItemsCount()).isGreaterThan(0);

			// 1. Revoke refresh session family -> same signed access token is immediately UNAUTHENTICATED
			tenantTransactionExecutor.executeSystemTransaction(() -> {
				refreshTokenRepository.revokeAllActiveByUserId(sessionRevokeUserId, Instant.now());
				return null;
			});
			assertGrpcCallFailsWithCode(sessionChannel, Status.Code.UNAUTHENTICATED);

			// 2. Deactivate user account -> same signed access token is immediately UNAUTHENTICATED
			UserEntity targetDisabledUser = userRepository.findById(deactivatedUserId).orElseThrow();
			targetDisabledUser.updateAccess(targetDisabledUser.getRole(), false, Instant.now());
			userRepository.saveAndFlush(targetDisabledUser);
			assertGrpcCallFailsWithCode(deactivatedChannel, Status.Code.UNAUTHENTICATED);

			// 3. Change user password -> pre-change access token is immediately UNAUTHENTICATED
			UserEntity targetPasswordUser = userRepository.findById(passwordChangeUserId).orElseThrow();
			targetPasswordUser.changePassword(
				passwordEncoder.encode("RotatedSecret!2027"),
				Instant.now().plusSeconds(5)
			);
			userRepository.saveAndFlush(targetPasswordUser);
			assertGrpcCallFailsWithCode(passwordChannel, Status.Code.UNAUTHENTICATED);
		} finally {
			rawChannel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
		}
	}

	@Test
	void grpcInterceptorRejectsMalformedOptionalClaimsAndMapsDatabaseSaturationToUnavailable() {
		UUID userId = UUID.randomUUID();
		UUID tenantId = UUID.randomUUID();
		Instant issuedAt = Instant.now().minusSeconds(5);
		Instant expiresAt = Instant.now().plusSeconds(300);

		AccessTokenPrincipalVerifier alwaysActiveVerifier = new AccessTokenPrincipalVerifier(null, null, null, null) {
			@Override
			public VerificationResult verifyActivePrincipal(
				UUID principalUserId,
				UUID tokenTenantId,
				UUID sessionFamilyId,
				String tokenRole,
				Long tokenPasswordVersionMillis,
				boolean bypassCache
			) {
				return new VerificationResult(true, null);
			}
		};

		// 1. Malformed "sid" claim is rejected with UNAUTHENTICATED instead of bypassing session check
		Jwt malformedSidJwt = Jwt.withTokenValue("tok-bad-sid")
			.header("alg", "RS256")
			.subject(userId.toString())
			.claim("role", "TENANT_ADMIN")
			.claim("tenant_id", tenantId.toString())
			.claim("sid", "not-a-valid-uuid")
			.issuedAt(issuedAt)
			.expiresAt(expiresAt)
			.build();
		assertThat(invokeInterceptorAndCaptureStatus(malformedSidJwt, alwaysActiveVerifier).getCode())
			.isEqualTo(Status.Code.UNAUTHENTICATED);

		// 2. Non-numeric "pwd_ver" claim is rejected with UNAUTHENTICATED instead of bypassing password-version check
		Jwt malformedPasswordVersionJwt = Jwt.withTokenValue("tok-bad-pwdver")
			.header("alg", "RS256")
			.subject(userId.toString())
			.claim("role", "TENANT_ADMIN")
			.claim("tenant_id", tenantId.toString())
			.claim("pwd_ver", "not-a-number")
			.issuedAt(issuedAt)
			.expiresAt(expiresAt)
			.build();
		assertThat(invokeInterceptorAndCaptureStatus(malformedPasswordVersionJwt, alwaysActiveVerifier).getCode())
			.isEqualTo(Status.Code.UNAUTHENTICATED);

		// 3. Database pool saturation during live principal verification maps to Status.UNAVAILABLE
		AccessTokenPrincipalVerifier saturatedVerifier = new AccessTokenPrincipalVerifier(null, null, null, null) {
			@Override
			public VerificationResult verifyActivePrincipal(
				UUID principalUserId,
				UUID tokenTenantId,
				UUID sessionFamilyId,
				String tokenRole,
				Long tokenPasswordVersionMillis,
				boolean bypassCache
			) {
				throw new CannotGetJdbcConnectionException(
					"Failed to obtain JDBC Connection",
					new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out")
				);
			}
		};
		Jwt validJwt = Jwt.withTokenValue("tok-valid")
			.header("alg", "RS256")
			.subject(userId.toString())
			.claim("role", "TENANT_ADMIN")
			.claim("tenant_id", tenantId.toString())
			.claim("sid", UUID.randomUUID().toString())
			.claim("pwd_ver", issuedAt.toEpochMilli())
			.issuedAt(issuedAt)
			.expiresAt(expiresAt)
			.build();
		assertThat(invokeInterceptorAndCaptureStatus(validJwt, saturatedVerifier).getCode())
			.isEqualTo(Status.Code.UNAVAILABLE);
	}

	private static ListExperimentRunsResponse listRunsWithToken(Channel channel) {
		return ClientCalls.blockingUnaryCall(
			channel,
			ExperimentLabGrpcDescriptor.LIST_EXPERIMENT_RUNS,
			CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS),
			ListExperimentRunsRequest.newBuilder().setLimit(2).build()
		);
	}

	private static void assertGrpcCallFailsWithCode(Channel channel, Status.Code expectedCode) {
		assertThatThrownBy(() -> listRunsWithToken(channel))
			.isInstanceOf(StatusRuntimeException.class)
			.extracting(exception -> ((StatusRuntimeException) exception).getStatus().getCode())
			.isEqualTo(expectedCode);
	}

	private static Status invokeInterceptorAndCaptureStatus(
		Jwt decodedJwt,
		AccessTokenPrincipalVerifier principalVerifier
	) {
		JwtGrpcServerInterceptor interceptor = new JwtGrpcServerInterceptor(rawToken -> decodedJwt, principalVerifier);
		AtomicReference<Status> closedStatus = new AtomicReference<>();
		AtomicBoolean forwardedToHandler = new AtomicBoolean(false);
		ServerCall<ListExperimentRunsRequest, ListExperimentRunsResponse> capturingCall = new ServerCall<>() {
			@Override
			public void request(int numMessages) {
			}

			@Override
			public void sendHeaders(Metadata headers) {
			}

			@Override
			public void sendMessage(ListExperimentRunsResponse message) {
			}

			@Override
			public void close(Status status, Metadata trailers) {
				closedStatus.set(status);
			}

			@Override
			public boolean isCancelled() {
				return false;
			}

			@Override
			public MethodDescriptor<ListExperimentRunsRequest, ListExperimentRunsResponse> getMethodDescriptor() {
				return ExperimentLabGrpcDescriptor.LIST_EXPERIMENT_RUNS;
			}
		};
		Metadata headers = new Metadata();
		headers.put(JwtGrpcServerInterceptor.AUTHORIZATION_KEY, "Bearer " + decodedJwt.getTokenValue());
		interceptor.interceptCall(capturingCall, headers, (serverCall, metadata) -> {
			forwardedToHandler.set(true);
			return new ServerCall.Listener<>() {};
		});
		assertThat(forwardedToHandler.get()).isFalse();
		assertThat(closedStatus.get()).isNotNull();
		return closedStatus.get();
	}

	private static List<ExperimentStreamEvent> collectStream(Channel channel, StreamExperimentRequest req) {
		Iterator<ExperimentStreamEvent> it = ClientCalls.blockingServerStreamingCall(
			channel,
			ExperimentLabGrpcDescriptor.STREAM_EXPERIMENT_RUN,
			CallOptions.DEFAULT.withDeadlineAfter(30, TimeUnit.SECONDS),
			req
		);
		List<ExperimentStreamEvent> events = new ArrayList<>();
		while (it.hasNext()) {
			events.add(it.next());
		}
		return events;
	}

	private static Channel withBearerToken(Channel base, String token) {
		Metadata headers = new Metadata();
		headers.put(JwtGrpcServerInterceptor.AUTHORIZATION_KEY, "Bearer " + token);
		return ClientInterceptors.intercept(base, MetadataUtils.newAttachHeadersInterceptor(headers));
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
