// ---
// title: external-simulator/test/ExternalSimulatorArchitectureTest
// description: 'external-simulator 전 모듈의 균일 DDD-1 4계층 구조, 컨트롤러 HTTP 클라이언트 직접 호출 차단 및 순환 의존을 검증하는 ArchUnit 8규칙 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] external-simulator도 settlebook-api와 동일한 DDD-1 4계층 경계를 ArchUnit으로 자동 강제해
//   컨트롤러 내부 RestClient 직접 호출이나 도메인 계층의 프레임워크 오염을 빌드 시점에 차단해야 한다.
// [동작] com.settlebook.simulator 바이트코드와 src/main/java 모듈 구조를 스캔해 필드 주입 금지, 컨트롤러→infra/RestClient 금지,
//   domain 순수성, application→api 금지, infra→api 금지, 전 모듈 균일 4계층(api/application/domain/infra) 구비 및 무순환을 검증한다.
// [확인] ./gradlew :external-simulator:check로 검증한다.
// [한계] 정적 바이트코드 의존성만 검사하며 런타임 HTTP 응답 계약은 AccountingErpSimulatorTests에서 검증한다.

package com.settlebook.simulator;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

@AnalyzeClasses(
	packages = "com.settlebook.simulator",
	importOptions = {
		ImportOption.DoNotIncludeTests.class,
		ImportOption.DoNotIncludeJars.class
	}
)
class ExternalSimulatorArchitectureTest {

	@ArchTest
	static final ArchRule noFieldInjection = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

	@ArchTest
	static final ArchRule noStandardStreams = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

	@ArchTest
	static final ArchRule controllersMustNotUseRestClientOrInfraDirectly = noClasses()
		.that().areAnnotatedWith(RestController.class)
		.should().dependOnClassesThat().areAssignableTo(RestClient.class)
		.orShould().dependOnClassesThat().resideInAPackage("com.settlebook.simulator.*.infra..");

	@ArchTest
	static final ArchRule domainLayersMustRemainPure = noClasses()
		.that().resideInAPackage("com.settlebook.simulator.*.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"com.settlebook.simulator.*.api..",
			"com.settlebook.simulator.*.application..",
			"com.settlebook.simulator.*.infra..",
			"org.springframework..",
			"tools.jackson..",
			"javax.crypto..",
			"jakarta.validation.."
		);

	private static final Set<String> ALLOWED_DDD_LAYER_NAMES = Set.of("api", "application", "domain", "infra");
	private static final List<String> REQUIRED_DDD_LAYER_NAMES = List.of("api", "application", "domain", "infra");

	@ArchTest
	static final ArchRule applicationLayersMustNotDependOnApiControllers = noClasses()
		.that().resideInAPackage("com.settlebook.simulator.*.application..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.simulator.*.api..");

	@ArchTest
	static final ArchRule infraLayersMustNotDependOnApiControllers = noClasses()
		.that().resideInAPackage("com.settlebook.simulator.*.infra..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.simulator.*.api..");

	@ArchTest
	static void everySimulatorBusinessModuleMustDeclareAllFourDddLayers(JavaClasses importedClasses) throws IOException {
		assertThat(importedClasses).isNotEmpty();
		Path sourceRoot = Path.of("src/main/java/com/settlebook/simulator");
		assertThat(sourceRoot).exists();
		List<String> violations = new ArrayList<>();
		try (Stream<Path> entries = Files.list(sourceRoot)) {
			for (Path moduleDirectory : entries.filter(Files::isDirectory).sorted().toList()) {
				validateSimulatorModuleLayers(moduleDirectory.getFileName().toString(), moduleDirectory, violations);
			}
		}
		assertThat(violations)
			.as("Every external-simulator business module must declare non-empty api/application/domain/infra layers")
			.isEmpty();
	}

	@ArchTest
	static void topLevelModulesMustBeFreeOfCycles(JavaClasses importedClasses) {
		slices()
			.matching("com.settlebook.simulator.(*)..")
			.should().beFreeOfCycles()
			.check(importedClasses);
	}

	private static void validateSimulatorModuleLayers(String moduleName, Path moduleDirectory, List<String> violations) throws IOException {
		try (Stream<Path> children = Files.list(moduleDirectory)) {
			for (Path child : children.sorted().toList()) {
				String childName = child.getFileName().toString();
				if (Files.isRegularFile(child) && childName.endsWith(".java")) {
					violations.add(moduleName + "/" + childName + " is flat under module root; place into api/application/domain/infra");
				} else if (Files.isDirectory(child) && !ALLOWED_DDD_LAYER_NAMES.contains(childName)) {
					violations.add(moduleName + "/" + childName + " is not an approved DDD layer (api/application/domain/infra)");
				}
			}
		}
		for (String requiredLayer : REQUIRED_DDD_LAYER_NAMES) {
			if (!containsJavaSourceFile(moduleDirectory.resolve(requiredLayer))) {
				violations.add(moduleName + " is missing non-empty required DDD layer: " + requiredLayer + "/");
			}
		}
	}

	private static boolean containsJavaSourceFile(Path directory) throws IOException {
		if (!Files.isDirectory(directory)) {
			return false;
		}
		try (Stream<Path> files = Files.walk(directory)) {
			return files.anyMatch(path -> Files.isRegularFile(path) && path.toString().endsWith(".java"));
		}
	}
}
