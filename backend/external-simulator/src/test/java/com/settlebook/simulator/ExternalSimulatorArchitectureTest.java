// ---
// title: external-simulator/test/ExternalSimulatorArchitectureTest
// description: 'external-simulator 모듈의 DDD-1 4계층 경계, 컨트롤러 HTTP 클라이언트 직접 호출 차단 및 순환 의존을 검증하는 ArchUnit 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] external-simulator도 settlebook-api와 동일한 DDD-1 4계층 경계를 ArchUnit으로 자동 강제해
//   컨트롤러 내부 RestClient 직접 호출이나 도메인 계층의 프레임워크 오염을 빌드 시점에 차단해야 한다.
// [동작] com.settlebook.simulator 바이트코드를 스캔해 필드 주입 금지, 컨트롤러→infra/RestClient 금지,
//   domain 순수성, infra→api 역참조 금지, 모듈 무순환을 검증한다.
// [확인] ./gradlew :external-simulator:check로 검증한다.
// [한계] 정적 바이트코드 의존성만 검사하며 런타임 HTTP 응답 계약은 AccountingErpSimulatorTests에서 검증한다.

package com.settlebook.simulator;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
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

	@ArchTest
	static final ArchRule infraLayersMustNotDependOnApiControllers = noClasses()
		.that().resideInAPackage("com.settlebook.simulator.*.infra..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.simulator.*.api..");

	@ArchTest
	static void topLevelModulesMustBeFreeOfCycles(JavaClasses importedClasses) {
		slices()
			.matching("com.settlebook.simulator.(*)..")
			.should().beFreeOfCycles()
			.check(importedClasses);
	}
}
