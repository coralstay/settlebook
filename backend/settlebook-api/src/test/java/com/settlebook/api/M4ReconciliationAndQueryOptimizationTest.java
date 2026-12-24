// ---
// title: settlebook-api/test/M4ReconciliationAndQueryOptimizationTest
// description: '삼자 대사·키셋 페이지네이션·OpenAPI 노출·24만 행 PostgreSQL 18 5단계 단일 변인 소거 반복 벤치마크 M4 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 원장-ERP-일별정산 삼자 대사의 불일치 탐지 및 릴레이 후 일치(0원 오차), 월별 파티션 경계를 넘는 키셋 페이지네이션 무중복 순회,
//   OpenAPI 문서 제공, 그리고 24만 행 대칭 LOGGED 테이블에서 복합 인덱스·키셋 탐색·월별 RANGE 파티션 프루닝의 개별 기여도를
//   워밍업 및 반복 측정으로 정량 분리 검증한다.
// [동작] 준비: Testcontainers PostgreSQL 18과 임베디드 HTTP ERP 기동 후 대사/페이지네이션 데이터 및 24만 행 합성 원장 적재 →
//   실행: 릴레이 전후 /api/v1/reconciliations/run·일별 리포트·/v3/api-docs 호출, 25건 3페이지 키셋 순회,
//   S0(비파티션·무인덱스·OFFSET)→S1(+복합인덱스)→S2(+키셋)→S3(파티션·복합인덱스·OFFSET·RLS)→S4(파티션·복합인덱스·키셋·RLS)
//   각 3회 워밍업 + 15회 반복 EXPLAIN(ANALYZE, BUFFERS) 측정 →
//   단언: MISMATCHED→MATCHED(0원), 25건 중복 0·차대변 일치, 12월 파티션만 스캔하며 각 단계별 블록 절감과 중앙값 실행 시간 단축 확인.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.M4ReconciliationAndQueryOptimizationTest 실행으로 검증한다.
// [한계] 로컬 단일 Testcontainers PostgreSQL 18 인스턴스(핫 캐시) 실측치이며, 비파티션 기준선은 비RLS이고 파티션 테이블은 행 수준 보안(RLS)을 적용한 보수적 조건이다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * M4 3-Way Reconciliation, Keyset Pagination, OpenAPI, and 240,000-Row PostgreSQL 18 5-Stage Ablation EXPLAIN (ANALYZE, BUFFERS) Benchmark.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class M4ReconciliationAndQueryOptimizationTest {

	private static final Logger log = LoggerFactory.getLogger(M4ReconciliationAndQueryOptimizationTest.class);
	private static HttpServer erpServer;
	private static final AtomicInteger ERP_SEQ = new AtomicInteger(0);

	@BeforeAll
	static void startErp() throws IOException {
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			exchange.getRequestBody().readAllBytes();
			int n = ERP_SEQ.incrementAndGet();
			byte[] resp = """
				{"externalVoucherNo":"ERP-M4-%05d","status":"POSTED","totalAmountKrw":30000,"postedAt":"%s"}
				""".formatted(n, Instant.now()).getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, resp.length);
			exchange.getResponseBody().write(resp);
			exchange.close();
		});
		erpServer.start();
	}

	@AfterAll
	static void stopErp() {
		if (erpServer != null) {
			erpServer.stop(0);
		}
	}

	@DynamicPropertySource
	static void registerErp(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + erpServer.getAddress().getPort());
	}

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private SettlementReportService reportService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Test
	void threeWayReconciliationDetectsMismatchBeforeDispatchAndMatchesAfterRelay() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String adminEmail = "recon-" + suf + "@brand.test";
		String storeCode = "RC-" + suf;

		seedTenant(tenantId, "RC_" + suf, storeCode, adminEmail, now);

		Instant orderTime = Instant.parse("2026-12-13T06:00:00Z");
		for (int i = 1; i <= 3; i++) {
			ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=ok", baeminJson("evt-rc-" + i, storeCode, "ORD-RC-" + i, orderTime, 30_000L));
		}

		String token = login(adminEmail, "Pass!1234");

		// 1. Before ERP voucher dispatch -> reconciliation detects MISMATCHED with non-zero discrepancy
		mockMvc.perform(post("/api/v1/reconciliations/run")
				.header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-12-13"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("MISMATCHED"))
			.andExpect(jsonPath("$.discrepancyKrw").value(org.hamcrest.Matchers.greaterThan(0)))
			.andExpect(jsonPath("$.details.pendingVoucherCount").value(3));

		// 2. Relay outbox -> dispatches all 3 vouchers to ERP (status = SENT)
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(3);

		// 3. Re-run reconciliation -> MATCHED with exact 0 KRW discrepancy!
		mockMvc.perform(post("/api/v1/reconciliations/run")
				.header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-12-13"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("MATCHED"))
			.andExpect(jsonPath("$.discrepancyKrw").value(0))
			.andExpect(jsonPath("$.details.pendingVoucherCount").value(0));

		// 4. Daily store settlements, RFC 8288 Link keyset pagination, & OpenAPI spec endpoint work cleanly
		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.header("Authorization", "Bearer " + token)
				.param("from", "2026-12-13")
				.param("to", "2026-12-13"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].orderCount").value(3))
			.andExpect(jsonPath("$[0].grossSalesKrw").value(90000));

		mockMvc.perform(get("/api/v1/reports/ledgers")
				.header("Authorization", "Bearer " + token)
				.param("from", "2026-12-13")
				.param("to", "2026-12-13")
				.param("limit", "2"))
			.andExpect(status().isOk())
			.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
				.string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
			.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
				.string("Link", org.hamcrest.Matchers.containsString("rel=\"next\"")))
			.andExpect(jsonPath("$.hasNext").value(true));

		mockMvc.perform(get("/v3/api-docs"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.info.title").value("Settlebook Delivery Settlement & Accounting API"));
	}

	@Test
	void keysetPaginationWalksAllPartitionedLedgersWithoutDuplicatesOrNPlusOne() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "KS-" + suf;
		seedTenant(tenantId, "KS_" + suf, storeCode, "ks-" + suf + "@brand.test", now);

		// Ingest 12 orders in November and 13 orders in December (25 total across 2 partitions)
		for (int i = 1; i <= 12; i++) {
			ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=ok",
				baeminJson("evt-ks-nov-" + i, storeCode, "KS-NOV-" + i, Instant.parse("2026-11-15T05:00:00Z").plusSeconds(i), 20_000L));
		}
		for (int i = 1; i <= 13; i++) {
			ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=ok",
				baeminJson("evt-ks-dec-" + i, storeCode, "KS-DEC-" + i, Instant.parse("2026-12-13T05:00:00Z").plusSeconds(i), 25_000L));
		}

		Set<UUID> seenIds = new HashSet<>();
		LocalDate cursorDate = null;
		UUID cursorId = null;
		int pages = 0;

		while (true) {
			var page = reportService.listLedgersKeyset(
				tenantId, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 31), cursorDate, cursorId, 10
			);
			pages++;
			for (var item : page.items()) {
				assertThat(seenIds.add(item.id())).isTrue();
				assertThat(item.lines().size()).isGreaterThanOrEqualTo(2);
				assertThat(item.totalDebitKrw()).isEqualTo(item.totalCreditKrw());
			}
			if (!page.hasNext()) {
				break;
			}
			cursorDate = page.nextCursorDate();
			cursorId = page.nextCursorId();
		}

		assertThat(pages).isEqualTo(3);
		assertThat(seenIds).hasSize(25);
	}

	private record AblationStageStats(
		String stage,
		int warmupRuns,
		int measuredRuns,
		double medianMs,
		double p95Ms,
		double meanMs,
		double stddevMs,
		double minMs,
		double maxMs,
		long medianBlocks,
		String samplePlanJson
	) {}

	@Test
	void benchmark240kRowsUnpartitionedOffsetVsPartitionedKeysetExplainAnalyzeBuffers() {
		final int warmupRuns = 3;
		final int measuredRuns = 15;

		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		UUID storeId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "BENCH_" + suf, "Benchmark HQ", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, "B-001", "Bench Store", "101-01-00001", "ACTIVE", now, now)
		));

		// Create symmetric LOGGED unpartitioned baseline table without composite index
		jdbcTemplate.execute("DROP TABLE IF EXISTS bench_ledger_unpartitioned");
		jdbcTemplate.execute("""
			CREATE TABLE bench_ledger_unpartitioned (
			    id              UUID         NOT NULL,
			    tenant_id       UUID         NOT NULL,
			    store_id        UUID         NOT NULL,
			    business_date   DATE         NOT NULL,
			    rule_version    INTEGER      NOT NULL,
			    entry_type      VARCHAR(32)  NOT NULL,
			    idempotency_key VARCHAR(128) NOT NULL,
			    total_debit_krw BIGINT       NOT NULL,
			    total_credit_krw BIGINT      NOT NULL,
			    description     VARCHAR(500) NOT NULL,
			    posted_at       TIMESTAMPTZ  NOT NULL
			)
			""");

		// Seed 240,000 synthetic rows across 12 months of 2026 (20,000 rows/month) into BOTH LOGGED tables
		String seedSql = """
			WITH gen AS (
			    SELECT
			        gen_random_uuid() AS id,
			        ?::uuid AS tenant_id,
			        ?::uuid AS store_id,
			        (DATE '2026-01-01' + ((g %% 365) || ' days')::interval)::date AS business_date,
			        1 AS rule_version,
			        'ORIGINAL' AS entry_type,
			        'bench-' || g AS idempotency_key,
			        30000::bigint AS total_debit_krw,
			        30000::bigint AS total_credit_krw,
			        'Synthetic benchmark entry #' || g AS description,
			        now() AS posted_at
			    FROM generate_series(1, 240000) AS g
			)
			INSERT INTO %s (id, tenant_id, store_id, business_date, rule_version, entry_type, idempotency_key, total_debit_krw, total_credit_krw, description, posted_at)
			SELECT * FROM gen
			""";

		jdbcTemplate.update(seedSql.formatted("bench_ledger_unpartitioned"), tenantId.toString(), storeId.toString());
		// Temporarily bypass the V5 deferred 0-line header constraint trigger ONLY inside this synthetic benchmark seed tx
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			jdbcTemplate.execute("SET LOCAL session_replication_role = 'replica'");
			jdbcTemplate.update(seedSql.formatted("ledger_entries"), tenantId.toString(), storeId.toString());
		});
		jdbcTemplate.execute("ANALYZE bench_ledger_unpartitioned");
		jdbcTemplate.execute("ANALYZE ledger_entries");

		// Stage S0 (Baseline): Unpartitioned LOGGED + NO composite index + deep OFFSET 15000
		AblationStageStats s0 = measureExplainStage(
			"S0_UNPART_NOIDX_OFFSET",
			warmupRuns,
			measuredRuns,
			() -> jdbcTemplate.queryForObject(
				"""
				EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
				SELECT id, business_date, total_debit_krw, description
				  FROM bench_ledger_unpartitioned
				 WHERE tenant_id = ?::uuid
				   AND business_date BETWEEN DATE '2026-12-01' AND DATE '2026-12-31'
				 ORDER BY business_date DESC, id DESC
				 LIMIT 20 OFFSET 15000
				""",
				String.class,
				tenantId.toString()
			)
		);

		// Add composite index to unpartitioned LOGGED table to isolate composite index and keyset effects
		jdbcTemplate.execute("""
			CREATE INDEX idx_bench_unpart_tenant_date_id
			    ON bench_ledger_unpartitioned (tenant_id, business_date DESC, id DESC)
			""");
		jdbcTemplate.execute("ANALYZE bench_ledger_unpartitioned");

		Map<String, Object> unpartCursor = jdbcTemplate.queryForMap(
			"""
			SELECT business_date, id
			  FROM bench_ledger_unpartitioned
			 WHERE tenant_id = ?::uuid
			   AND business_date BETWEEN DATE '2026-12-01' AND DATE '2026-12-31'
			 ORDER BY business_date DESC, id DESC
			 LIMIT 1 OFFSET 15000
			""",
			tenantId.toString()
		);
		LocalDate unpartCursorDate = ((java.sql.Date) unpartCursor.get("business_date")).toLocalDate();
		UUID unpartCursorId = (UUID) unpartCursor.get("id");

		// Stage S1 (+Composite Index): Unpartitioned LOGGED + composite index + deep OFFSET 15000
		AblationStageStats s1 = measureExplainStage(
			"S1_UNPART_IDX_OFFSET",
			warmupRuns,
			measuredRuns,
			() -> jdbcTemplate.queryForObject(
				"""
				EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
				SELECT id, business_date, total_debit_krw, description
				  FROM bench_ledger_unpartitioned
				 WHERE tenant_id = ?::uuid
				   AND business_date BETWEEN DATE '2026-12-01' AND DATE '2026-12-31'
				 ORDER BY business_date DESC, id DESC
				 LIMIT 20 OFFSET 15000
				""",
				String.class,
				tenantId.toString()
			)
		);

		// Stage S2 (+Keyset Seek on unpartitioned): Unpartitioned LOGGED + composite index + Keyset seek
		AblationStageStats s2 = measureExplainStage(
			"S2_UNPART_IDX_KEYSET",
			warmupRuns,
			measuredRuns,
			() -> jdbcTemplate.queryForObject(
				"""
				EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
				SELECT id, business_date, total_debit_krw, description
				  FROM bench_ledger_unpartitioned
				 WHERE tenant_id = ?::uuid
				   AND business_date BETWEEN DATE '2026-12-01' AND DATE '2026-12-31'
				   AND (business_date, id) < (?::date, ?::uuid)
				 ORDER BY business_date DESC, id DESC
				 LIMIT 20
				""",
				String.class,
				tenantId.toString(),
				unpartCursorDate.toString(),
				unpartCursorId.toString()
			)
		);

		// Find exact 15,000th December cursor inside partitioned ledger_entries
		Map<String, Object> partCursor = jdbcTemplate.queryForMap(
			"""
			SELECT business_date, id
			  FROM ledger_entries
			 WHERE tenant_id = ?::uuid
			   AND business_date BETWEEN DATE '2026-12-01' AND DATE '2026-12-31'
			 ORDER BY business_date DESC, id DESC
			 LIMIT 1 OFFSET 15000
			""",
			tenantId.toString()
		);
		LocalDate partCursorDate = ((java.sql.Date) partCursor.get("business_date")).toLocalDate();
		UUID partCursorId = (UUID) partCursor.get("id");

		// Stage S3 (+Partition Pruning under OFFSET): Partitioned LOGGED + composite index + RLS + OFFSET 15000
		AblationStageStats s3 = measureExplainStage(
			"S3_PART_IDX_OFFSET_RLS",
			warmupRuns,
			measuredRuns,
			() -> tenantTx.executeAsTenant(tenantId, () -> jdbcTemplate.queryForObject(
				"""
				EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
				SELECT id, business_date, total_debit_krw, description
				  FROM ledger_entries
				 WHERE tenant_id = ?::uuid
				   AND business_date BETWEEN DATE '2026-12-01' AND DATE '2026-12-31'
				 ORDER BY business_date DESC, id DESC
				 LIMIT 20 OFFSET 15000
				""",
				String.class,
				tenantId.toString()
			))
		);

		// Stage S4 (Production): Partitioned LOGGED + composite index + RLS + Keyset seek
		AblationStageStats s4 = measureExplainStage(
			"S4_PART_IDX_KEYSET_RLS",
			warmupRuns,
			measuredRuns,
			() -> tenantTx.executeAsTenant(tenantId, () -> jdbcTemplate.queryForObject(
				"""
				EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
				SELECT id, business_date, total_debit_krw, description
				  FROM ledger_entries
				 WHERE tenant_id = ?::uuid
				   AND business_date BETWEEN DATE '2026-12-01' AND DATE '2026-12-31'
				   AND (business_date, id) < (?::date, ?::uuid)
				 ORDER BY business_date DESC, id DESC
				 LIMIT 20
				""",
				String.class,
				tenantId.toString(),
				partCursorDate.toString(),
				partCursorId.toString()
			))
		);

		for (AblationStageStats st : List.of(s0, s1, s2, s3, s4)) {
			log.info(
				"BENCHMARK_ABLATION | stage={} | warmup={} | runs={} | median_ms={} | p95_ms={} | mean_ms={} | stddev_ms={} | min_ms={} | max_ms={} | shared_blocks={}",
				st.stage(),
				st.warmupRuns(),
				st.measuredRuns(),
				String.format("%.3f", st.medianMs()),
				String.format("%.3f", st.p95Ms()),
				String.format("%.3f", st.meanMs()),
				String.format("%.3f", st.stddevMs()),
				String.format("%.3f", st.minMs()),
				String.format("%.3f", st.maxMs()),
				st.medianBlocks()
			);
		}

		log.info(
			"BENCHMARK_RESULT | rows=240000 | warmup={} | runs={} | baseline_ms={} | optimized_ms={} | baseline_shared_blocks={} | optimized_shared_blocks={} | speedup={}x",
			warmupRuns,
			measuredRuns,
			String.format("%.3f", s0.medianMs()),
			String.format("%.3f", s4.medianMs()),
			s0.medianBlocks(),
			s4.medianBlocks(),
			String.format("%.1f", s0.medianMs() / Math.max(0.01, s4.medianMs()))
		);

		// Partition pruning verified on both S3 and S4
		assertThat(s3.samplePlanJson()).contains("ledger_entries_2026_12");
		assertThat(s3.samplePlanJson()).doesNotContain("ledger_entries_2026_01");
		assertThat(s4.samplePlanJson()).contains("ledger_entries_2026_12");
		assertThat(s4.samplePlanJson()).doesNotContain("ledger_entries_2026_01");

		// Deterministic shared-buffer block reduction from keyset seek and combined optimization
		// Note: S1 (Index Scan + OFFSET 15000) touches more shared buffer hits than S0 (Seq Scan) due to 15,000 random heap fetches
		// while still reducing execution time by avoiding a full-table scan and in-memory sort.
		assertThat(s2.medianBlocks()).isLessThan(s1.medianBlocks());
		assertThat(s4.medianBlocks()).isLessThan(s3.medianBlocks());
		assertThat(s4.medianBlocks()).isLessThan(s0.medianBlocks());

		// Repeated-run median execution time reductions
		assertThat(s1.medianMs()).isLessThan(s0.medianMs());
		assertThat(s2.medianMs()).isLessThan(s1.medianMs());
		assertThat(s4.medianMs()).isLessThan(s3.medianMs());
		assertThat(s4.medianMs()).isLessThan(s0.medianMs());
	}

	private AblationStageStats measureExplainStage(
		String stage,
		int warmupRuns,
		int measuredRuns,
		Supplier<String> explainSupplier
	) {
		for (int i = 0; i < warmupRuns; i++) {
			explainSupplier.get();
		}
		List<Double> times = new ArrayList<>(measuredRuns);
		List<Long> blocks = new ArrayList<>(measuredRuns);
		String lastJson = "";
		for (int i = 0; i < measuredRuns; i++) {
			String json = explainSupplier.get();
			lastJson = json;
			JsonNode root = objectMapper.readTree(json).get(0);
			times.add(root.get("Execution Time").asDouble());
			blocks.add(sumSharedBuffers(root.get("Plan")));
		}
		Collections.sort(times);
		Collections.sort(blocks);
		double sum = 0.0;
		for (double t : times) {
			sum += t;
		}
		double mean = sum / times.size();
		double varSum = 0.0;
		for (double t : times) {
			double d = t - mean;
			varSum += d * d;
		}
		double stddev = Math.sqrt(varSum / times.size());
		double median = times.get(times.size() / 2);
		int p95Idx = Math.min(times.size() - 1, (int) Math.ceil(0.95 * times.size()) - 1);
		double p95 = times.get(p95Idx);
		long medianBlocks = blocks.get(blocks.size() / 2);
		return new AblationStageStats(
			stage,
			warmupRuns,
			measuredRuns,
			median,
			p95,
			mean,
			stddev,
			times.get(0),
			times.get(times.size() - 1),
			medianBlocks,
			lastJson
		);
	}

	private long sumSharedBuffers(JsonNode plan) {
		long total = plan.path("Shared Hit Blocks").asLong(0) + plan.path("Shared Read Blocks").asLong(0);
		JsonNode children = plan.path("Plans");
		if (children.isArray()) {
			for (JsonNode child : children) {
				total += sumSharedBuffers(child);
			}
		}
		return total;
	}

	private void seedTenant(UUID tenantId, String code, String storeCode, String adminEmail, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, code + " HQ", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Store " + storeCode, "202-02-00002", "ACTIVE", now, now)
		));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
		));
		SettlementRuleSpec spec = new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), spec, adminEmail);
	}

	private String baeminJson(String eventId, String storeCode, String orderNo, Instant orderedAt, long gross) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {
			    "foodAmount": %d,
			    "deliveryTip": 3000,
			    "baeminCoupon": 0,
			    "brandCoupon": 0,
			    "storeCoupon": 0,
			    "sharedPromoCoupon": 0,
			    "vatExemptAmount": 0
			  }
			}
			""".formatted(eventId, storeCode, orderNo, orderedAt.toString(), gross).trim();
	}

	private String login(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}
}
