// ---
// title: settlebook-api/test/ArchitectureBoundaryTest
// description: '계층 경계·순수 공유 커널·DDD+JPA+jOOQ 책임 분리·OpenFeature 격리·JPA 지연 로딩·엔티티/도메인 세터 금지·모든 인스턴스 필드 private 강제·부동소수점 금지·PreAuthorize 필수·순환 의존성을 강제하는 ArchUnit 23규칙 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 정산 코어·공유 커널·풍부한 도메인 모델의 순수성, DDD+JPA(단건 쓰기)+jOOQ(대량 3자 대사/집합 쿼리) 경계,
//   응용 서비스의 원시 jOOQ·JdbcTemplate 우회 차단, OpenFeature 피처 계층의 영속성 무의존, 부동소수점 화폐 금지,
//   컨트롤러 영속성 직접 접근 차단, 보호 API @PreAuthorize 누락과 모듈 순환 의존을 빌드 시점에 자동 강제한다.
// [동작] 준비: @AnalyzeClasses로 com.settlebook.api 운영 바이트코드 전체 스캔 →
//   실행: 23개 @ArchTest 규칙 평가(일반 규칙·공유 커널·풍부한 도메인 모델·DDD/JPA/jOOQ 경계·OpenFeature 격리·JPA 지연 로딩·엔티티/도메인 캡슐화·private 필드 강제·보안·무순환 슬라이스) →
//   단언: 모든 아키텍처 불변식 위반 0건 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew :settlebook-api:check).
// [한계] 정적 바이트코드 의존성만 검사하므로 런타임 @PreAuthorize SpEL 표현식 오타나 동적 리플렉션 우회,
//   그리고 테스트 코드 자체(DoNotIncludeTests)의 규칙 위반은 검출하지 않는다.

package com.settlebook.api;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JODATIME;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.settlebook.api.ingestion.DailySettlementDelta;
import com.settlebook.api.ingestion.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.NormalizedOrder;
import com.settlebook.api.maintenance.MaintenanceRetentionWorker;
import com.settlebook.api.outbox.OutboxMessage;
import com.settlebook.api.outbox.OutboxRelayWorker;
import com.settlebook.api.reconciliation.ReconciliationService;
import com.settlebook.api.reconciliation.ReconciliationSnapshot;
import com.settlebook.api.reconciliation.SettlementReportService;
import com.settlebook.api.security.AuthController;
import com.settlebook.api.security.JwksController;
import com.settlebook.api.voucher.AccountingErpClient;
import com.settlebook.api.voucher.AccountingVoucher;
import com.settlebook.api.voucher.VoucherDispatchService;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.util.Calendar;
import java.util.Date;
import org.jooq.DSLContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Automated ArchUnit architectural guardrails preventing layer violations, cycle introduction,
 * pure-core/rich-domain I/O leakage, raw SQL leakage into application services, floating-point money bugs,
 * and unprotected API endpoints.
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
		.that().resideOutsideOfPackages("..jooq..", "..proto..")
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
	static final ArchRule noFloatingPointFieldsInSettlementCoreKernelOrDomain = fields()
		.that().areDeclaredInClassesThat().resideInAnyPackage("..kernel..", "..settlement.engine..", "..settlement.rule..", "..domain..", "..order..")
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
		.that().resideInAPackage("com.settlebook.api.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"com.settlebook.api.security..",
			"com.settlebook.api.ingestion..",
			"com.settlebook.api.outbox..",
			"com.settlebook.api.voucher..",
			"com.settlebook.api.reconciliation..",
			"com.settlebook.api.settlement.api..",
			"com.settlebook.api.settlement.service..",
			"com.settlebook.api.config.."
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
		.and().areDeclaredInClassesThat().areNotAssignableTo(JwksController.class)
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

	@ArchTest
	static final ArchRule sharedKernelMustHaveZeroFrameworkOrAppDependencies = classes()
		.that().resideInAPackage("..kernel..")
		.should().onlyDependOnClassesThat().resideInAnyPackage("java..", "com.settlebook.api.kernel..");

	@ArchTest
	static final ArchRule domainModelsMustHaveZeroPersistenceWebOrFrameworkLeakage = noClasses()
		.that().areAssignableTo(AccountingVoucher.class)
		.or().areAssignableTo(OutboxMessage.class)
		.or().areAssignableTo(ReconciliationSnapshot.class)
		.or().areAssignableTo(NormalizedOrder.class)
		.or().areAssignableTo(DailySettlementDelta.class)
		.should().dependOnClassesThat().resideInAnyPackage(
			"org.jooq..",
			"jakarta.persistence..",
			"org.springframework..",
			"tools.jackson.."
		);

	@ArchTest
	static final ArchRule applicationServicesMustDelegateSqlToRepositoryAdapters = noClasses()
		.that().areAssignableTo(DeliveryEventIngestionService.class)
		.or().areAssignableTo(VoucherDispatchService.class)
		.or().areAssignableTo(OutboxRelayWorker.class)
		.or().areAssignableTo(ReconciliationService.class)
		.or().areAssignableTo(SettlementReportService.class)
		.or().areAssignableTo(MaintenanceRetentionWorker.class)
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class);

	@ArchTest
	static final ArchRule jpaAssociationsMustEnforceLazyFetch = fields()
		.that().areDeclaredInClassesThat().areAnnotatedWith(Entity.class)
		.should(new ArchCondition<>("never use FetchType.EAGER on JPA associations (always LAZY or ID reference)") {
			@Override
			public void check(JavaField field, ConditionEvents events) {
				if (field.isAnnotatedWith(ManyToOne.class) && field.getAnnotationOfType(ManyToOne.class).fetch() != FetchType.LAZY) {
					events.add(SimpleConditionEvent.violated(field, field.getFullName() + " uses @ManyToOne without FetchType.LAZY"));
				}
				if (field.isAnnotatedWith(OneToOne.class) && field.getAnnotationOfType(OneToOne.class).fetch() != FetchType.LAZY) {
					events.add(SimpleConditionEvent.violated(field, field.getFullName() + " uses @OneToOne without FetchType.LAZY"));
				}
				if (field.isAnnotatedWith(OneToMany.class) && field.getAnnotationOfType(OneToMany.class).fetch() != FetchType.LAZY) {
					events.add(SimpleConditionEvent.violated(field, field.getFullName() + " uses @OneToMany without FetchType.LAZY"));
				}
				if (field.isAnnotatedWith(ManyToMany.class) && field.getAnnotationOfType(ManyToMany.class).fetch() != FetchType.LAZY) {
					events.add(SimpleConditionEvent.violated(field, field.getFullName() + " uses @ManyToMany without FetchType.LAZY"));
				}
				if (field.isAnnotatedWith(ElementCollection.class) && field.getAnnotationOfType(ElementCollection.class).fetch() != FetchType.LAZY) {
					events.add(SimpleConditionEvent.violated(field, field.getFullName() + " uses @ElementCollection without FetchType.LAZY"));
				}
			}
		});

	@ArchTest
	static final ArchRule applicationServicesMustNotDependOnRawJdbcTemplateOrEntityManager = noClasses()
		.that().areAnnotatedWith(Service.class)
		.should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(EntityManager.class)
		.orShould().dependOnClassesThat().areAssignableTo(DSLContext.class);

	@ArchTest
	static final ArchRule singleAggregateLedgerPostingWriteAdapterMustUseJpaOnly = noClasses()
		.that().haveSimpleName("LedgerPostingRepository")
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class)
		.orShould().dependOnClassesThat().areAssignableTo(JdbcTemplate.class);

	@ArchTest
	static final ArchRule repositoriesMustNotBypassJpaOrJooqWithRawJdbcTemplate = noClasses()
		.that().areAnnotatedWith(Repository.class)
		.should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class);

	@ArchTest
	static final ArchRule openFeatureLayerMustStayDecoupledFromPersistenceAdapters = noClasses()
		.that().resideInAPackage("..feature..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"jakarta.persistence..",
			"org.jooq..",
			"org.springframework.jdbc..",
			"org.springframework.data.."
		);

	@ArchTest
	static final ArchRule jpaEntitiesAndRichDomainModelsMustNeverExposePublicSetters = noMethods()
		.that().areDeclaredInClassesThat().areAnnotatedWith(Entity.class)
		.or().areDeclaredInClassesThat().areAssignableTo(AccountingVoucher.class)
		.or().areDeclaredInClassesThat().areAssignableTo(OutboxMessage.class)
		.or().areDeclaredInClassesThat().areAssignableTo(ReconciliationSnapshot.class)
		.or().areDeclaredInClassesThat().areAssignableTo(NormalizedOrder.class)
		.or().areDeclaredInClassesThat().areAssignableTo(DailySettlementDelta.class)
		.and().arePublic()
		.should().haveNameMatching("set[A-Z].*")
		.because("JPA entities and rich domain models must forbid @Data/@Setter and mutate state only through intention-revealing domain methods");

	@ArchTest
	static final ArchRule jpaEntitiesMustDeclareProtectedNoArgConstructor = classes()
		.that().areAnnotatedWith(Entity.class)
		.should(new ArchCondition<>("declare a protected (non-public) no-arg constructor for Hibernate proxies") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				boolean hasProtectedNoArg = item.getConstructors().stream()
					.anyMatch(c -> c.getRawParameterTypes().isEmpty() && c.getModifiers().contains(JavaModifier.PROTECTED));
				boolean hasPublicNoArg = item.getConstructors().stream()
					.anyMatch(c -> c.getRawParameterTypes().isEmpty() && c.getModifiers().contains(JavaModifier.PUBLIC));
				if (!hasProtectedNoArg || hasPublicNoArg) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " must declare a protected (and not public) no-arg constructor"
					));
				}
			}
		});

	@ArchTest
	static final ArchRule allInstanceFieldsMustBePrivate = fields()
		.that().areDeclaredInClassesThat().resideOutsideOfPackages("..jooq..", "..proto..")
		.and().areNotStatic()
		.and().doNotHaveModifier(JavaModifier.SYNTHETIC)
		.should().bePrivate()
		.because("Every object must encapsulate its state strictly via private fields and receive collaborators through constructor injection");
}
