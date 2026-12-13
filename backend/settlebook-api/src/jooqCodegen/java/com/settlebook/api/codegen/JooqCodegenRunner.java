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
 * Generates type-safe jOOQ classes from Flyway migrations executed against a real PostgreSQL 17 instance.
 *
 * If JOOQ_DB_URL is set, runs against that database; otherwise provisions an ephemeral
 * PostgreSQL 17 Testcontainers instance so monthly partitions, JSONB, and RLS policies
 * are faithfully introspected without third-party Gradle plugin version coupling.
 */
public final class JooqCodegenRunner {

	private static final String POSTGRES_IMAGE = "postgres:17-alpine";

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
					.withExcludes("flyway_schema_history|.*_[0-9]{4}_[0-9]{2}"))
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
