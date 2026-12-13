// ---
// title: settlebook-api/codegen/JooqCodegenRunner
// description: 'Flyway 마이그레이션과 PostgreSQL 18 기반 jOOQ 타입 안전 코드 생성 실행기'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 서드파티 Gradle 플러그인 버전 결합 없이 PostgreSQL 18 고유 기능(월별 범위 파티션, JSONB,
//   행 수준 보안 정책)이 반영된 스키마에서 jOOQ 타입 안전 클래스를 생성하기 위해 별도 실행기를 둔다.
// [동작] 인자 2개(migrationDir, outputDir)를 받아 환경 변수 JOOQ_DB_URL이 지정되면 해당 데이터베이스에,
//   없으면 Testcontainers 기반 임시 postgres:18-alpine 컨테이너에 연결한다. Flyway.migrate()로 SQL
//   마이그레이션을 적용한 뒤 org.jooq.codegen.GenerationTool로 public 스키마를 역공학해
//   com.settlebook.api.jooq 패키지에 불변 레코드·불변 데이터 객체·java.time 타입을 생성하며,
//   flyway_schema_history와 월별·기본 자식 파티션(.*_[0-9]{4}_[0-9]{2}, .*_default)은 제외한다.
// [확인] ./gradlew :settlebook-api:generateJooq 작업이 compileJava 선행 단계로 실행되어
//   com.settlebook.api.jooq 생성물이 컴파일되며, 생성된 테이블 클래스를 사용하는
//   M1FoundationIntegrationTest·M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest·
//   M3PubSubEmulatorIntegrationTest·M4ReconciliationAndQueryOptimizationTest에서 간접 검증됨.
// [한계] JOOQ_DB_URL 미지정 시 로컬 Docker 데몬이 필요하며, 기본 접속 계정이 개발용 값
//   (settlebook_admin / settlebook_admin_dev)으로 설정되어 있어 외부 데이터베이스 대상 실행 시
//   환경 변수 재정의가 필요하다. 또한 별도 jooqCodegen 소스 세트에 속해 ArchitectureBoundaryTest의
//   main 패키지 스캔 대상에는 포함되지 않는다.

package com.settlebook.api.codegen;

import org.flywaydb.core.Flyway;
import org.jooq.codegen.GenerationTool;
import org.jooq.meta.jaxb.Configuration;
import org.jooq.meta.jaxb.Database;
import org.jooq.meta.jaxb.Generate;
import org.jooq.meta.jaxb.Generator;
import org.jooq.meta.jaxb.Jdbc;
import org.jooq.meta.jaxb.Target;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Generates type-safe jOOQ classes from Flyway migrations executed against a real PostgreSQL 18 instance.
 *
 * If JOOQ_DB_URL is set, runs against that database; otherwise provisions an ephemeral
 * PostgreSQL 18 Testcontainers instance so monthly partitions, JSONB, and RLS policies
 * are faithfully introspected without third-party Gradle plugin version coupling.
 */
public final class JooqCodegenRunner {

	private static final String POSTGRES_IMAGE = "postgres:18-alpine";

	private JooqCodegenRunner() {
	}

	public static void main(String[] args) throws Exception {
		if (args.length < 2) {
			throw new IllegalArgumentException("Usage: JooqCodegenRunner <migrationDir> <outputDir>");
		}
		String migrationDir = args[0];
		String outputDir = args[1];

		String externalUrl = System.getenv("JOOQ_DB_URL");
		if (externalUrl != null && !externalUrl.isBlank()) {
			String user = System.getenv().getOrDefault("JOOQ_DB_USER", "settlebook_admin");
			String pass = System.getenv().getOrDefault("JOOQ_DB_PASSWORD", "settlebook_admin_dev");
			migrateAndGenerate(externalUrl, user, pass, migrationDir, outputDir);
			return;
		}

		try (PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse(POSTGRES_IMAGE))
			.withDatabaseName("settlebook_jooq_codegen")
			.withUsername("settlebook_admin")
			.withPassword("settlebook_admin_dev")) {
			postgres.start();
			migrateAndGenerate(
				postgres.getJdbcUrl(),
				postgres.getUsername(),
				postgres.getPassword(),
				migrationDir,
				outputDir
			);
		}
	}

	private static void migrateAndGenerate(
		String jdbcUrl,
		String username,
		String password,
		String migrationDir,
		String outputDir
	) throws Exception {
		Flyway.configure()
			.dataSource(jdbcUrl, username, password)
			.locations("filesystem:" + migrationDir)
			.cleanDisabled(true)
			.load()
			.migrate();

		Configuration config = new Configuration()
			.withJdbc(new Jdbc()
				.withDriver("org.postgresql.Driver")
				.withUrl(jdbcUrl)
				.withUser(username)
				.withPassword(password))
			.withGenerator(new Generator()
				.withName("org.jooq.codegen.JavaGenerator")
				.withDatabase(new Database()
					.withName("org.jooq.meta.postgres.PostgresDatabase")
					.withInputSchema("public")
					.withIncludes(".*")
					.withExcludes("flyway_schema_history|.*_[0-9]{4}_[0-9]{2}|.*_default"))
				.withGenerate(new Generate()
					.withRecords(true)
					.withImmutablePojos(true)
					.withFluentSetters(true)
					.withJavaTimeTypes(true)
					.withValidationAnnotations(false))
				.withTarget(new Target()
					.withPackageName("com.settlebook.api.jooq")
					.withDirectory(outputDir)));

		GenerationTool.generate(config);
	}
}
