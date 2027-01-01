plugins {
	java
	jacoco
	id("org.springframework.boot") version "4.2.1"
	id("io.spring.dependency-management") version "1.1.7"
	id("info.solidsoft.pitest") version "1.19.0"
	id("com.google.protobuf") version "0.10.1"
}

group = "com.settlebook"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

repositories {
	maven {
		name = "GoogleMavenCentralMirror"
		url = uri("https://maven-central.storage-download.googleapis.com/maven2")
	}
	mavenCentral()
}

extra["springCloudGcpVersion"] = "9.0.0"
extra["springCloudVersion"] = "2026.0.0"
extra["tomcat.version"] = "11.0.29" // CVE-2026-118028 (CRITICAL) remediated in Apache Tomcat 11.0.29
val protocVersion = "4.33.6"

val jooqCodegenSourceSet = sourceSets.create("jooqCodegen") {
	java.srcDir("src/jooqCodegen/java")
}

configurations[jooqCodegenSourceSet.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[jooqCodegenSourceSet.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-jooq")
	implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-restclient")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1")
	implementation("com.google.cloud:spring-cloud-gcp-starter-pubsub")
	implementation("org.flywaydb:flyway-database-postgresql")
	implementation("org.springframework.cloud:spring-cloud-starter-circuitbreaker-resilience4j")
	implementation("com.github.ben-manes.caffeine:caffeine")
	implementation("io.lettuce:lettuce-core")
	implementation("dev.openfeature:sdk:1.23.0")
	implementation("io.grpc:grpc-netty-shaded")
	implementation("io.grpc:grpc-protobuf")
	implementation("io.grpc:grpc-stub")
	compileOnly("javax.annotation:javax.annotation-api:1.3.2")
	compileOnly("org.projectlombok:lombok")
	annotationProcessor("org.projectlombok:lombok")
	runtimeOnly("io.micrometer:micrometer-registry-prometheus")
	implementation("p6spy:p6spy:3.9.1")
	runtimeOnly("org.postgresql:postgresql")

	add(jooqCodegenSourceSet.implementationConfigurationName, "org.jooq:jooq-codegen")
	add(jooqCodegenSourceSet.implementationConfigurationName, "org.testcontainers:testcontainers-postgresql")

	testCompileOnly("org.projectlombok:lombok")
	testAnnotationProcessor("org.projectlombok:lombok")
	testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-starter-jooq-test")
	testImplementation("org.springframework.boot:spring-boot-starter-opentelemetry-test")
	testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server-test")
	testImplementation("org.springframework.boot:spring-boot-starter-security-test")
	testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-gcloud")
	testImplementation("org.testcontainers:testcontainers-grafana")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-postgresql")
	testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
	testImplementation("org.quicktheories:quicktheories:0.26")
	testImplementation("net.jqwik:jqwik:1.10.2")
	testImplementation("io.grpc:grpc-inprocess")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

dependencyManagement {
	imports {
		mavenBom("com.google.cloud:spring-cloud-gcp-dependencies:${property("springCloudGcpVersion")}")
		mavenBom("org.springframework.cloud:spring-cloud-dependencies:${property("springCloudVersion")}")
		// Align OpenTelemetry API/SDK versions with Spring Boot 4.2.1 (prevents GCP libraries-bom downgrading opentelemetry-api to 1.62.0)
		mavenBom("io.opentelemetry:opentelemetry-bom:1.69.1")
	}
}

val jooqGeneratedDir = layout.buildDirectory.dir("generated-src/jooq/main")

sourceSets["main"].java.srcDir(jooqGeneratedDir)
sourceSets["main"].extensions.configure<org.gradle.api.file.SourceDirectorySet>("proto") {
	srcDir("../../contracts/proto")
}

protobuf {
	protoc {
		artifact = "com.google.protobuf:protoc:$protocVersion"
	}
}

val generateJooq = tasks.register<JavaExec>("generateJooq") {
	group = "jooq"
	description = "Runs Flyway migrations on PostgreSQL 18 and generates type-safe jOOQ classes."
	classpath = jooqCodegenSourceSet.runtimeClasspath
	mainClass.set("com.settlebook.api.codegen.JooqCodegenRunner")

	val migrationDir = file("src/main/resources/db/migration")
	inputs.dir(migrationDir)
	outputs.dir(jooqGeneratedDir)

	args(
		migrationDir.absolutePath,
		jooqGeneratedDir.get().asFile.absolutePath
	)
}

tasks.named("compileJava") {
	dependsOn(generateJooq)
}

tasks.withType<Test> {
	useJUnitPlatform()
	maxHeapSize = "2g"
	systemProperty("spring.test.context.cache.maxSize", "8")
	System.getProperty("settlebook.experiment.output")?.let {
		systemProperty("settlebook.experiment.output", it)
	}
	System.getProperty("settlebook.p6spy.telemetryPath")?.let {
		systemProperty("settlebook.p6spy.telemetryPath", it)
	}
	finalizedBy(tasks.jacocoTestReport)
}

jacoco {
	toolVersion = "0.8.16"
}

val jacocoExcludes = listOf(
	"com/settlebook/api/jooq/**",
	"com/settlebook/api/proto/**",
	"com/settlebook/api/SettlebookApiApplication*",
	"com/settlebook/api/config/LocalDemoDataSeeder*"
)

tasks.jacocoTestReport {
	dependsOn(tasks.test)
	classDirectories.setFrom(
		sourceSets["main"].output.asFileTree.matching {
			exclude(jacocoExcludes)
		}
	)
	reports {
		xml.required.set(true)
		html.required.set(true)
	}
}

tasks.jacocoTestCoverageVerification {
	dependsOn(tasks.test)
	classDirectories.setFrom(
		sourceSets["main"].output.asFileTree.matching {
			exclude(jacocoExcludes)
		}
	)
	violationRules {
		rule {
			limit {
				counter = "LINE"
				value = "COVEREDRATIO"
				minimum = "0.80".toBigDecimal()
			}
		}
		rule {
			element = "PACKAGE"
			includes = listOf(
				"com.settlebook.api.kernel",
				"com.settlebook.api.settlement.domain.engine",
				"com.settlebook.api.settlement.domain.rule"
			)
			limit {
				counter = "LINE"
				value = "COVEREDRATIO"
				minimum = "0.90".toBigDecimal()
			}
			limit {
				counter = "BRANCH"
				value = "COVEREDRATIO"
				minimum = "0.80".toBigDecimal()
			}
		}
	}
}

tasks.named("check") {
	dependsOn(tasks.jacocoTestCoverageVerification)
}

pitest {
	junit5PluginVersion.set("1.2.3")
	targetClasses.set(
		setOf(
			"com.settlebook.api.kernel.*",
			"com.settlebook.api.accounting.domain.AccountingPeriodRules",
			"com.settlebook.api.settlement.domain.engine.*",
			"com.settlebook.api.settlement.domain.rule.*",
			"com.settlebook.api.voucher.domain.AccountingVoucher",
			"com.settlebook.api.voucher.infra.ErpClientProperties",
			"com.settlebook.api.outbox.domain.OutboxMessage",
			"com.settlebook.api.outbox.domain.VoucherCreatedEvent",
			"com.settlebook.api.reconciliation.application.CsvExportFormatter",
			"com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator",
			"com.settlebook.api.reconciliation.domain.ReconciliationSnapshot",
			"com.settlebook.api.ingestion.domain.NormalizedOrder",
			"com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand",
			"com.settlebook.api.ingestion.infra.BaeminSimNormalizer",
			"com.settlebook.api.ingestion.infra.CoupangEatsSimNormalizer",
			"com.settlebook.api.ingestion.infra.YogiyoSimNormalizer",
			"com.settlebook.api.ingestion.infra.WebhookJsonExtractor",
			"com.settlebook.api.ingestion.domain.DailySettlementDelta",
			"com.settlebook.api.admin.domain.AdminSecretMasker",
			"com.settlebook.api.security.infra.crypto.TotpAuthenticator",
			"com.settlebook.api.audit.application.SecurityAuditAnomalyAnalyzer",
			"com.settlebook.api.order.domain.PartialRefundCalculator",
			"com.settlebook.api.analytics.application.AbExperimentStatistics",
			"com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester",
			"com.settlebook.api.analytics.application.TelemetrySampleAccumulators",
			"com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator",
			"com.settlebook.api.caching.domain.SlidingWindowCacheTracker"
		)
	)
	targetTests.set(
		setOf(
			"com.settlebook.api.DomainModelInvariantTest",
			"com.settlebook.api.FailurePointSafeguardTest",
			"com.settlebook.api.ingestion.infra.YogiyoSimNormalizerPropertyAndUnitTest",
			"com.settlebook.api.outbox.application.OutboxAndSubscriberSafeguardTest",
			"com.settlebook.api.reconciliation.application.CsvExportFormatterPropertyTest",
			"com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluatorUnitTest",
			"com.settlebook.api.settlement.domain.engine.*",
			"com.settlebook.api.admin.application.AdminSecretMaskerPropertyTest",
			"com.settlebook.api.security.infra.crypto.TotpAuthenticatorTest",
			"com.settlebook.api.audit.application.SecurityAuditAnomalyAnalyzerTest",
			"com.settlebook.api.order.domain.PartialRefundCalculatorTest",
			"com.settlebook.api.analytics.application.AbExperimentStatisticsTest",
			"com.settlebook.api.kernel.DatabaseSaturationDetectorTest",
			"com.settlebook.api.kernel.InFlightReadCoalescerTest",
			"com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluatorTest",
			"com.settlebook.api.verification.PitestBoundaryMutantKillTest"
		)
	)
	threads.set(4)
	outputFormats.set(setOf("HTML", "XML"))
	timestampedReports.set(false)
	mutationThreshold.set(90)
}

afterEvaluate {
	configurations.matching { it.name.contains("Classpath") || it.name == "pitest" }.configureEach {
		resolutionStrategy.eachDependency {
			if (requested.group == "org.junit.platform" && requested.name == "junit-platform-launcher") {
				useVersion("6.1.3")
				because("Align junit-platform-launcher with Spring Boot 4.2 JUnit 6.1.3")
			}
		}
	}
}
