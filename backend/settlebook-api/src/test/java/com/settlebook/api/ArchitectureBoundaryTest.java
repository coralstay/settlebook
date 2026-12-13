// ---
// title: settlebook-api/test/ArchitectureBoundaryTest
// description: '계층 경계·순수 정산 코어 격리·부동소수점 금지·PreAuthorize 필수·순환 의존성을 강제하는 ArchUnit 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 필드 주입·표준 스트림·레거시 Date/Calendar 사용을 막고, 정산 계산 코어의 입출력·프레임워크 격리,
//   금액 도메인 부동소수점 금지, 컨트롤러의 영속성 우회 차단, 보호 API의 @PreAuthorize 누락과 모듈 순환 의존을 자동 차단한다.
// [동작] 준비: @AnalyzeClasses로 테스트·JAR를 제외한 com.settlebook.api 운영 바이트코드 전체 스캔 →
//   실행: 12개 @ArchTest 규칙 평가(일반 코딩 규칙·패키지 의존성·어노테이션·최상위 슬라이스 무순환) →
//   단언: 모든 아키텍처 불변식 위반 0건 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 정적 바이트코드 의존성만 검사하므로 런타임 @PreAuthorize SpEL 표현식 오타나 동적 리플렉션 우회,
//   그리고 테스트 코드 자체(DoNotIncludeTests)의 규칙 위반은 검출하지 않는다.

package com.settlebook.api;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JODATIME;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.settlebook.api.security.AuthController;
import com.settlebook.api.voucher.AccountingErpClient;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Table;
import java.util.Calendar;
import java.util.Date;
import org.jooq.DSLContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Automated ArchUnit architectural guardrails preventing layer violations, cycle introduction,
 * pure-core I/O leakage, floating-point money bugs, and unprotected API endpoints.
 */
@AnalyzeClasses(
	packages = "com.settlebook.api",
	importOptions = {
		ImportOption.DoNotIncludeTests.class,
		ImportOption.DoNotIncludeJars.class
	}
)
class ArchitectureBoundaryTest {

	@ArchTest
	static final ArchRule noFieldInjection = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

	@ArchTest
	static final ArchRule noStandardStreams = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

	@ArchTest
	static final ArchRule noJodaTime = NO_CLASSES_SHOULD_USE_JODATIME;

	@ArchTest
	static final ArchRule noLegacyDateOrCalendar = noClasses()
		.that().resideOutsideOfPackage("..jooq..")
		.should().dependOnClassesThat().areAssignableTo(Date.class)
		.orShould().dependOnClassesThat().areAssignableTo(Calendar.class);

	@ArchTest
	static final ArchRule pureFunctionalSettlementCoreMustHaveZeroIoOrFrameworkLeakage = noClasses()
		.that().resideInAnyPackage("..settlement.engine..", "..settlement.rule..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"jakarta.persistence..",
			"org.jooq..",
			"org.springframework.jdbc..",
			"org.springframework.data..",
			"org.springframework.web..",
			"org.springframework.security..",
			"com.settlebook.api.domain..",
			"com.settlebook.api.outbox..",
			"com.settlebook.api.voucher..",
			"com.settlebook.api.ingestion.."
		);

	@ArchTest
	static final ArchRule noFloatingPointFieldsInSettlementCoreOrDomain = fields()
		.that().areDeclaredInClassesThat().resideInAnyPackage("..settlement.engine..", "..settlement.rule..", "..domain..")
		.should().notHaveRawType(float.class)
		.andShould().notHaveRawType(Float.class)
		.andShould().notHaveRawType(double.class)
		.andShould().notHaveRawType(Double.class);

	@ArchTest
	static final ArchRule domainEntitiesMustResideInDomainPackageAndDeclareTable = classes()
		.that().areAnnotatedWith(Entity.class)
		.should().resideInAPackage("..domain..")
		.andShould().beAnnotatedWith(Table.class);

	@ArchTest
	static final ArchRule domainPackageMustNotDependOnOuterApplicationLayers = noClasses()
		.that().resideInAPackage("..domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"..security..",
			"..ingestion..",
			"..outbox..",
			"..voucher..",
			"..reconciliation..",
			"..settlement.api..",
			"..settlement.service..",
			"..config.."
		);

	@ArchTest
	static final ArchRule controllersMustNotBypassServiceLayerToTouchPersistence = noClasses()
		.that().areAnnotatedWith(RestController.class)
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class)
		.orShould().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(EntityManager.class)
		.orShould().dependOnClassesThat().haveSimpleNameEndingWith("Repository");

	@ArchTest
	static final ArchRule externalAccountingErpClientMustOnlyBeAccessedByVoucherBoundary = noClasses()
		.that().resideOutsideOfPackage("..voucher..")
		.should().dependOnClassesThat().areAssignableTo(AccountingErpClient.class);

	@ArchTest
	static final ArchRule everyProtectedApiControllerEndpointMustDeclareExplicitPreAuthorize = methods()
		.that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
		.and().areDeclaredInClassesThat().areNotAssignableTo(AuthController.class)
		.and().areDeclaredInClassesThat().resideOutsideOfPackage("..ingestion..")
		.and().arePublic()
		.and().areMetaAnnotatedWith(RequestMapping.class)
		.should().beAnnotatedWith(PreAuthorize.class);

	@ArchTest
	static void topLevelModulesMustBeFreeOfCycles(JavaClasses importedClasses) {
		slices()
			.matching("com.settlebook.api.(*)..")
			.should().beFreeOfCycles()
			.check(importedClasses);
	}
}
