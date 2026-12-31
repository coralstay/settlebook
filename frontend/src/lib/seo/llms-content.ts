// ---
// title: frontend/src/lib/seo/llms-content.ts
// description: '생성형 AI 검색 최적화(GEO) llmstxt.org 표준 /llms.txt 및 /llms-full.txt 단일 정본 콘텐츠'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2027-01-01'
// ---
// [왜] Next.js standalone 배포 및 Cloud Run 컨테이너에서 public/ 복사 누락 없이 /llms.txt와 /llms-full.txt를
//   항상 HTTP 200 UTF-8 마크다운으로 서빙하고, 프로젝트의 실제 정체성·아키텍처·실측 수치만 정직하게 제공해야 한다.
// [동작] LLMS_TXT_SUMMARY와 LLMS_TXT_FULL 상수 문자열을 App Router Route Handler(/llms.txt, /llms-full.txt)에 공급한다.
// [확인] src/lib/seo/site-config.test.ts 및 e2e/labs-ux-and-seo.spec.ts(/llms.txt·/llms-full.txt HTTP 200)로 검증한다.
// [한계] 용량·테스트 기준선 수치는 주요 리포트 갱신 시 함께 최신화한다.

export const LLMS_TXT_SUMMARY = `# Settlebook

> Settlebook is an Apache-2.0 open engineering project exploring multi-tenant Korean franchise delivery settlement, immutable double-entry accounting ledgers, 3-way reconciliation, concurrency lock engineering, and first-party OpenFeature A/B UX analytics.

## Project Character (Honest Scope)
- **Type**: Open-source technical architecture showcase and domain engineering project (not a paid commercial SaaS product).
- **Stack**: Java 25, Spring Boot 4.2, PostgreSQL 18 (Row-Level Security, monthly RANGE partitions, DEFERRABLE double-entry balance trigger), jOOQ + JPA (CQRS boundary), CNCF OpenFeature, Next.js 16 App Router, React 19, TypeScript, Terraform (Google Cloud Run / Cloud SQL $0-$10 budget guardrail).
- **License**: Apache-2.0 (deny=0, unknown=0 verified across all runtime dependencies).

## Core Product Routes (정산 서비스 기능)
- \`/\` — Integrated Settlement Dashboard (monthly gross/net sales KPIs, platform breakdown, OpenFeature A/B insight banner)
- \`/ledgers\` — Daily Store Settlement & Immutable Double-Entry Ledger Explorer (T-account lines, keyset pagination)
- \`/orders\` — Delivery Order Search & Tax-Prorated Partial Refund Workbench (VAT-prorated refund calculation + independent refund book)
- \`/rules\` — Versioned Tenant Settlement Rule Studio (commission, coupon split, progressive royalty, rounding strategy preview)
- \`/reconciliation\` — 3-Way Reconciliation (Platform vs Ledger vs ERP, 0 KRW target) & Accounting Period Close / Manual Adjustment
- \`/vouchers\` — Transactional Outbox Accounting Voucher Dispatch & Resilience4j Circuit Breaker Monitor
- \`/admin\` — Tenant Operations, Webhook Secret Rotation, PIPA Access Audit Inspection, Monthly Usage Metering & Portability Export

## Engineering Lab Routes (엔지니어링 실험실)
- \`/labs\` — Feature-to-Lab Architecture Matrix mapping each settlement feature to its concurrency race, lock mechanism, balance invariant, chaos recovery, and A/B UX experiment
- \`/labs/concurrency\` — 4-Axis Concurrency Control Lab comparing lock strategies (SELECT ... FOR UPDATE, @Version, PostgreSQL advisory locks) on progressive royalty tiers, concurrent partial refunds, and period close races
- \`/labs/simulator\` — Delivery Platform Webhook Signer (HMAC-SHA256) & External ERP Chaos Fault Injector (503, 429, timeout, commit-then-timeout)
- \`/labs/ux-analytics\` — First-Party Zero-PII UX Telemetry (clicks, scroll depth, rage clicks, native Web Vitals) & Backend OpenFeature A/B Two-Proportion Z-Test Report Console (JSON + CSV)
- \`/labs/caching\` — End-to-End 6-Layer Caching Strategy Console (Browser -> CDN Cache-Tag -> Next.js -> L4a Caffeine -> L4b Valkey Key-Only Pull -> L6 PostgreSQL 18, financial no-store security evidence, ms best-case / <= 2,000 ms warm ceiling, live stampede & key-only pull benchmarks)

## Machine-Readable Specifications & Vertical-Slice Context Router
- Single-source use-case & vertical-slice catalog (7 actors, 4 viewpoints, 12 slices, 100% reverse coverage over 76 API paths, 27 Flyway tables, 16 workflows, 14 routes): \`docs/specs/use-cases/catalog.json\` & \`docs/specs/slices/README.md\`
- Formal verification gates: Z3 SMT (\`scripts/verify_formal_invariants_z3.py\`, 10/10 UNSAT) & TLA+ TLC (\`formal/tla/PubSubOutboxVoucherProtocol.tla\`, 84,961 states / 0 violations)
- Full technical specification: \`/llms-full.txt\`
- Sitemap: \`/sitemap.xml\`
- Robots policy: \`/robots.txt\`
- Web App Manifest: \`/manifest.webmanifest\`
- Security contact: \`/.well-known/security.txt\`
`;

export const LLMS_TXT_FULL = `# Settlebook — Full Technical Reference for Generative Search (GEO)

## 1. Purpose and Honest Positioning
Settlebook is an Apache-2.0 open engineering project created to design, implement, load-test, and adversarially verify a realistic multi-tenant Korean franchise delivery settlement and accounting engine. It is a learning and architecture showcase project rather than a commercial enterprise service.

## 2. Core Financial and Architectural Invariants
1. **PostgreSQL 18 Row-Level Security (RLS)**: Non-superuser \`settlebook_app\` (\`NOBYPASSRLS\`) with \`ENABLE\` and \`FORCE ROW LEVEL SECURITY\` on tenant tables and fail-closed \`current_app_tenant_id()\`.
2. **Immutable Double-Entry Accounting Ledger**: \`ledger_entries\` and \`ledger_lines\` are monthly \`RANGE\`-partitioned, protected against \`UPDATE\`/\`DELETE\` by database triggers, and enforce \`SUM(DEBIT) == SUM(CREDIT)\` via a \`DEFERRABLE INITIALLY DEFERRED\` constraint trigger. Corrections happen only via zero-sum \`REVERSAL\` or explicit \`ADJUSTMENT\` entries.
3. **3-Way Reconciliation (0 KRW Target)**: Compares delivery platform order totals (including independent \`order_refund_events\`), internal double-entry ledger receivables, and external accounting ERP posted vouchers inside a \`REPEATABLE READ\` snapshot.
4. **Strict DDD + JPA + jOOQ Boundaries**: Enforced by 54 automated ArchUnit rules (+ 8 external-simulator rules) covering uniform DDD 4-layer packaging (\`api/application/domain/infra\`), pure \`kernel\` and \`settlement/engine\` with zero I/O or floating-point money, \`@Entity\` implementing \`Persistable\`, \`@Version\` on mutable aggregates, \`@Immutable\` on append-only entities, open-financial cache prohibition, and zero \`nativeQuery=true\` or raw jOOQ SQL strings.
5. **Frontend Mechanical Guardrails (Lauren Tan Style)**: Enforced by ESLint (\`--max-warnings 0\`) and \`frontend-architecture.test.ts\` (zero TypeScript suppression directives, zero direct HTTP calls in UI/hooks/pages, zero non-cryptographic pseudo-random calls, browser persistent storage restricted to theme preference only, 100% offline ISO/IEC 18004 SVG TOTP QR generation, and UI modules capped at \`<= 300\` lines with ESLint cyclomatic complexity \`<= 7\` (TypeScript) / \`<= 8\` (TSX)).

## 3. Separated Product vs. Engineering Lab Architecture
- **Core Product Workspace (정산 서비스 기능)**: \`/\`, \`/ledgers\`, \`/orders\`, \`/rules\`, \`/reconciliation\`, \`/vouchers\`, \`/admin\`.
- **Engineering Labs Workspace (엔지니어링 실험실)**:
  - \`/labs\`: Interactive Feature-to-Lab Matrix connecting each domain feature to its concrete failure mode and lock/balance proof.
  - \`/labs/concurrency\`: Live 4-axis comparison of consistency, throughput, p95 latency, and simplicity across lock strategies.
  - \`/labs/simulator\`: HMAC-SHA256 webhook simulator for 3 Korean delivery platforms plus ERP chaos injection and outbox replay.
  - \`/labs/ux-analytics\`: First-party $0 UX analytics collector (semantic click tagging via \`data-track-id\`, 25/50/75/100% scroll depth, rage-click detection, native \`PerformanceObserver\` Web Vitals) paired with server-authoritative CNCF OpenFeature A/B variant attribution (\`dashboard_insight_layout\`) and a pure Java two-proportion z-test (p-value, 95% confidence interval, JSON and formula-safe CSV export).
  - \`/labs/caching\`: End-to-end 6-layer caching console enforcing \`Cache-Control: no-store, private\` + \`CDN-Cache-Control: no-store\` on all financial endpoints (verified against Stripe, PayPal, Coinbase, Wise, RFC 6749, FAPI 2.0, UK Open Banking), ArchUnit Rule #44 blocking open financial caching, Single-Tier Cache Authority (Tier 0 L4a Caffeine + V21 8B Epoch vs Tier 1/2 Central Valkey 8 single-RTT MGET with Private-CA TLS & conditional Lua) with fail-open circuit breaker, 1,000 ms PostgreSQL read Fail-Fast (\`503 Retry-After: 2\`), and live telemetry/benchmarks.

## 4. Measured Local Capacity Baseline (k6 Stepped Arrival Rate, PostgreSQL 18)
- \`flat_ramp (pool=10, 20->200 RPS)\`: 3,980 2xx, 90.06 RPS sustained avg, 0 5xx, p50 40.23 ms, p95 920.20 ms, HikariCP 10/10 (pending=154), CPU 30.7%, 3-way reconciliation diff 0 KRW.
- \`flat_ramp (pool=4, Tier-0 replica parity, 20->200 RPS)\`: 3,741 2xx, 84.44 RPS sustained avg, 0 5xx, p50 406.10 ms, p95 1896.61 ms, HikariCP 4/4 (pending=196), CPU 28.2%, cumulative 10,084 orders reconciled at 0 KRW.
- \`tiered_contention (pool=10, single-store progressive royalty, 10->75 RPS)\`: 1,374 2xx, peak 75 RPS, 0 dropped, 0 5xx, p50 22.03 ms, p95 52.32 ms, diff 0 KRW.
- \`mixed_80_20 (pool=10, 80% reads / 20% webhooks, 30->240 RPS)\`: 4,949 2xx, peak 240 RPS, 0 dropped, 0 5xx, read p95 4.78 ms, write p95 27.67 ms, diff 0 KRW.
- Primary saturation driver is HikariCP connection concurrency (not JVM CPU/heap); Cloud Run \`max_instance_request_concurrency\` is aligned to 16 (4 * pool=4) with scale-out triggers documented in \`docs/reference/SLA_SLO_CONTRACT.md\`.

## 5. Privacy and Compliance Principles
- Zero third-party analytics trackers or paid SaaS SDKs (\`connect-src 'self'\` CSP intact).
- UX telemetry stores no PII, no raw form inputs, no email addresses, and no IP addresses, strips query strings from routes, respects \`Do Not Track\`, and provides an in-app opt-out switch.
`;
