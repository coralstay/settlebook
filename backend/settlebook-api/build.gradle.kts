plugins {
	java
	id("org.springframework.boot") version "4.2.0"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.settlebook"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

repositories {
	mavenCentral()
}

extra["springCloudGcpVersion"] = "9.0.0"
extra["springCloudVersion"] = "2026.0.0"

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
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
	implementation("com.google.cloud:spring-cloud-gcp-starter-pubsub")
	implementation("org.flywaydb:flyway-database-postgresql")
	implementation("org.springframework.cloud:spring-cloud-starter-circuitbreaker-resilience4j")
	runtimeOnly("io.micrometer:micrometer-registry-prometheus")
	runtimeOnly("org.postgresql:postgresql")

	add(jooqCodegenSourceSet.implementationConfigurationName, "org.jooq:jooq-codegen")
	add(jooqCodegenSourceSet.implementationConfigurationName, "org.testcontainers:testcontainers-postgresql")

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
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

dependencyManagement {
	imports {
		mavenBom("com.google.cloud:spring-cloud-gcp-dependencies:${property("springCloudGcpVersion")}")
		mavenBom("org.springframework.cloud:spring-cloud-dependencies:${property("springCloudVersion")}")
		// Align OpenTelemetry API/SDK versions with Spring Boot 4.2.0 (prevents GCP libraries-bom downgrading opentelemetry-api to 1.62.0)
		mavenBom("io.opentelemetry:opentelemetry-bom:1.68.0")
	}
}

val jooqGeneratedDir = layout.buildDirectory.dir("generated-src/jooq/main")

sourceSets["main"].java.srcDir(jooqGeneratedDir)

val generateJooq = tasks.register<JavaExec>("generateJooq") {
	group = "jooq"
	description = "Runs Flyway migrations on PostgreSQL 17 and generates type-safe jOOQ classes."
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
}
