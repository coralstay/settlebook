// ---
// title: settlebook-api/test/ArchitectureBoundaryTest
// description: '계층 경계·순수 공유 커널·DDD+JPA+jOOQ 책임 분리·모듈러 모놀리스 4개 컨텍스트 경계·전 모듈 균일 DDD 계층·보안·무순환을 강제하는 ArchUnit 54규칙 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 정산 코어·공유 커널·모든 모듈 도메인 모델의 순수성, DDD+JPA(단건 쓰기·Persistable·@Version·@Immutable)+jOOQ(대량 대사/집합 쿼리·원시 SQL 금지) 경계,
//   응용 계층의 인프라·전송·서블릿·암호화 직접 의존 차단, 소스 수준 정적 상수 임포트 우회 차단, 생성자 파라미터 상한(<=8),
//   부동소수점 화폐 금지, 보호 API 메서드별 @PreAuthorize 필수와 모듈 순환 의존을 빌드 시점에 자동 강제한다.
// [동작] 준비: @AnalyzeClasses로 com.settlebook.api 운영 바이트코드 전체 스캔 및 src/main/java 소스·모듈 구조 스캔 →
//   실행: 54개 @ArchTest 규칙 평가 →
//   단언: 모든 아키텍처·영속성·균일 DDD 계층·보안·생성자 크기 불변식 위반 0건 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew :settlebook-api:check).
// [한계] 정적 바이트코드·소스 임포트 검사만 수행하므로 런타임 @PreAuthorize SpEL 표현식 오타나 동적 리플렉션 우회,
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
import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.accounting.application.ManualAdjustmentService;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.LocalCacheStore;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.domain.AssignedIdEntity;
import com.settlebook.api.domain.settlement.DailyStoreSettlementEntity;
import com.settlebook.api.ingestion.api.DeliveryWebhookController;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.security.api.AuthController;
import com.settlebook.api.security.api.JwksController;
import com.settlebook.api.tenancy.infra.JdbcTenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.settlebook.api.voucher.infra.AccountingErpClient;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.hibernate.annotations.Immutable;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Persistable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Automated ArchUnit 54-rule architectural guardrail enforcing uniform DDD-1 4-layer purity across all business modules,
 * JPA (Persistable/@Version/@Immutable), jOOQ CQRS boundaries, Modular Monolith 4-context isolation,
 * source-level import hygiene, constructor budgets, pure settlement core, zero floating-point money,
 * and method-level security invariants.
 */
@AnalyzeClasses(
	packages = "com.settlebook.api",
	importOptions = {
		ImportOption.DoNotIncludeTests.class,
		ImportOption.DoNotIncludeJars.class
	}
)
class ArchitectureBoundaryTest {

	private static final int MAX_SPRING_BEAN_CONSTRUCTOR_PARAMETERS = 8;

	private static final Set<String> APPROVED_PUBLIC_AUTH_METHODS = Set.of("login", "refresh", "logout");

	private static final Set<String> APPROVED_JOOQ_ADAPTERS = Set.of(
		"AccountingSettlementProjectionRepository",
		"AdminRepository",
		"AcquisitionRepository",
		"UxAnalyticsRepository",
		"SecurityAuditRepository",
		"CacheVersionRepository",
		"ConcurrencyLabExperimentRepository",
		"DeliveryEventIngestionRepository",
		"MaintenanceRetentionRepository",
		"OrderQueryRepository",
		"OrderRefundQueryRepository",
		"OutboxMessageRepository",
		"ExternalReconciliationSourceRepository",
		"LedgerQueryRepository",
		"ReconciliationAggregationRepository",
		"ReconciliationAuditRepository",
		"SettlementReportRepository",
		"VoucherQueryRepository"
	);

	private static final Pattern INFRA_IMPORT_PATTERN = Pattern.compile(
		"^import\\s+(?:static\\s+)?com\\.settlebook\\.api\\.([a-z]+)\\.infra\\."
	);

	private static final Set<String> NON_BUSINESS_TOP_LEVEL_PACKAGES = Set.of(
		"config",
		"domain",
		"kernel",
		"jooq",
		"proto"
	);

	private static final Set<String> ALLOWED_DDD_LAYER_NAMES = Set.of("api", "application", "domain", "infra");

	private static final List<String> REQUIRED_DDD_LAYER_NAMES = List.of("application", "domain", "infra");

	private static final List<String> FORBIDDEN_MODULE_DOMAIN_IMPORT_PREFIXES = List.of(
		"org.springframework.stereotype.",
		"org.springframework.beans.",
		"org.springframework.web.",
		"org.springframework.data.",
		"org.springframework.jdbc.",
		"io.swagger.",
		"jakarta.validation.",
		"jakarta.persistence.",
		"org.jooq.",
		"tools.jackson.",
		"dev.openfeature.",
		"com.settlebook.api.domain."
	);

	// Rule 1
	@ArchTest
	static final ArchRule noFieldInjection = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

	// Rule 2
	@ArchTest
	static final ArchRule noStandardStreams = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

	// Rule 3
	@ArchTest
	static final ArchRule noJodaTime = NO_CLASSES_SHOULD_USE_JODATIME;

	// Rule 4
	@ArchTest
	static final ArchRule noLegacyDateOrCalendar = noClasses()
		.that().resideOutsideOfPackages("..jooq..", "..proto..")
		.should().dependOnClassesThat().areAssignableTo(Date.class)
		.orShould().dependOnClassesThat().areAssignableTo(Calendar.class);

	// Rule 5
	@ArchTest
	static final ArchRule pureFunctionalSettlementCoreMustHaveZeroIoOrFrameworkLeakage = noClasses()
		.that().resideInAnyPackage("..settlement.domain.engine..", "..settlement.domain.rule..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"jakarta.persistence..",
			"org.jooq..",
			"org.springframework.jdbc..",
			"org.springframework.data..",
			"org.springframework.web..",
			"org.springframework.security..",
			"org.springframework.stereotype..",
			"org.springframework.beans..",
			"com.settlebook.api.domain..",
			"com.settlebook.api.outbox..",
			"com.settlebook.api.voucher..",
			"com.settlebook.api.ingestion.."
		);

	// Rule 6
	@ArchTest
	static final ArchRule noFloatingPointFieldsInSettlementCoreKernelOrDomain = fields()
		.that().areDeclaredInClassesThat().resideInAnyPackage(
			"..kernel..",
			"com.settlebook.api.domain..",
			"..settlement.domain..",
			"..order..",
			"..accounting.domain..",
			"..ingestion.domain..",
			"..reconciliation.domain..",
			"..voucher.domain.."
		)
		.should().notHaveRawType(float.class)
		.andShould().notHaveRawType(Float.class)
		.andShould().notHaveRawType(double.class)
		.andShould().notHaveRawType(Double.class);

	// Rule 7
	@ArchTest
	static final ArchRule domainEntitiesMustResideInApprovedPersistencePackagesAndDeclareTable = classes()
		.that().areAnnotatedWith(Entity.class)
		.should().resideInAnyPackage("com.settlebook.api.domain..", "com.settlebook.api.*.infra.persistence..")
		.andShould().beAnnotatedWith(Table.class);

	// Rule 8
	@ArchTest
	static final ArchRule domainPackageMustNotDependOnOuterApplicationLayers = noClasses()
		.that().resideInAPackage("com.settlebook.api.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"com.settlebook.api.*.api..",
			"com.settlebook.api.*.application..",
			"com.settlebook.api.*.infra..",
			"com.settlebook.api.config.."
		);

	// Rule 9
	@ArchTest
	static final ArchRule controllersMustNotBypassServiceLayerToTouchPersistence = noClasses()
		.that().areAnnotatedWith(RestController.class)
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class)
		.orShould().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(EntityManager.class)
		.orShould().dependOnClassesThat().haveSimpleNameEndingWith("Repository");

	// Rule 10
	@ArchTest
	static final ArchRule externalAccountingErpClientMustOnlyBeAccessedByVoucherBoundary = noClasses()
		.that().resideOutsideOfPackage("..voucher..")
		.should().dependOnClassesThat().areAssignableTo(AccountingErpClient.class);

	// Rule 11
	@ArchTest
	static final ArchRule everyProtectedApiControllerEndpointMustDeclareExplicitPreAuthorize = methods()
		.that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
		.and().areDeclaredInClassesThat().areNotAssignableTo(JwksController.class)
		.and().areDeclaredInClassesThat().areNotAssignableTo(DeliveryWebhookController.class)
		.and().arePublic()
		.and().areMetaAnnotatedWith(RequestMapping.class)
		.should(new ArchCondition<>("declare @PreAuthorize unless explicitly allowlisted as public auth endpoint") {
			@Override
			public void check(JavaMethod method, ConditionEvents events) {
				if (method.isAnnotatedWith(PreAuthorize.class)) {
					return;
				}
				boolean isAllowlistedPublicAuth = method.getOwner().isAssignableTo(AuthController.class)
					&& APPROVED_PUBLIC_AUTH_METHODS.contains(method.getName());
				if (!isAllowlistedPublicAuth) {
					events.add(SimpleConditionEvent.violated(
						method,
						method.getFullName() + " must declare @PreAuthorize"
					));
				}
			}
		});

	// Rule 12
	@ArchTest
	static void topLevelModulesMustBeFreeOfCycles(JavaClasses importedClasses) {
		slices()
			.matching("com.settlebook.api.(*)..")
			.should().beFreeOfCycles()
			.check(importedClasses);
	}

	// Rule 13
	@ArchTest
	static final ArchRule sharedKernelMustHaveZeroFrameworkOrAppDependencies = classes()
		.that().resideInAPackage("..kernel..")
		.should().onlyDependOnClassesThat().resideInAnyPackage("java..", "com.settlebook.api.kernel..");

	// Rule 14
	@ArchTest
	static final ArchRule domainModelsMustHaveZeroPersistenceWebOrFrameworkLeakage = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"org.jooq..",
			"jakarta.persistence..",
			"org.springframework..",
			"tools.jackson.."
		);

	// Rule 15
	@ArchTest
	static final ArchRule applicationServicesMustDelegateSqlToRepositoryAdapters = noClasses()
		.that().areAssignableTo(DeliveryEventIngestionService.class)
		.or().areAssignableTo(VoucherDispatchService.class)
		.or().areAssignableTo(OutboxRelayWorker.class)
		.or().areAssignableTo(ReconciliationService.class)
		.or().areAssignableTo(SettlementReportService.class)
		.or().areAssignableTo(MaintenanceRetentionWorker.class)
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class);

	// Rule 16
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

	// Rule 17
	@ArchTest
	static final ArchRule applicationServicesMustNotDependOnRawJdbcTemplateOrEntityManager = noClasses()
		.that().areAnnotatedWith(Service.class)
		.or().resideInAPackage("com.settlebook.api.*.application..")
		.should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(EntityManager.class)
		.orShould().dependOnClassesThat().areAssignableTo(DSLContext.class);

	// Rule 18
	@ArchTest
	static final ArchRule singleAggregateLedgerPostingWriteAdapterMustUseJpaOnly = noClasses()
		.that().haveSimpleName("LedgerPostingRepository")
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class)
		.orShould().dependOnClassesThat().areAssignableTo(JdbcTemplate.class);

	// Rule 19
	@ArchTest
	static final ArchRule repositoriesMustNotBypassJpaOrJooqWithRawJdbcTemplate = noClasses()
		.that().areAnnotatedWith(Repository.class)
		.should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class);

	// Rule 20
	@ArchTest
	static final ArchRule openFeatureLayerMustStayDecoupledFromPersistenceAdapters = noClasses()
		.that().resideInAPackage("..feature..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"jakarta.persistence..",
			"org.jooq..",
			"org.springframework.jdbc..",
			"org.springframework.data.."
		);

	// Rule 21
	@ArchTest
	static final ArchRule jpaEntitiesAndRichDomainModelsMustNeverExposePublicSetters = noMethods()
		.that().areDeclaredInClassesThat().areAnnotatedWith(Entity.class)
		.or().areDeclaredInClassesThat().resideInAPackage("com.settlebook.api.*.domain..")
		.and().arePublic()
		.should().haveNameMatching("set[A-Z].*")
		.because("JPA entities and all module domain models must forbid @Data/@Setter and mutate state only through intention-revealing domain methods");

	// Rule 22
	@ArchTest
	static final ArchRule jpaEntitiesMustDeclareProtectedNoArgConstructor = classes()
		.that().areAnnotatedWith(Entity.class)
		.should(new ArchCondition<>("declare a protected (non-public) no-arg constructor for Hibernate proxies") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				boolean hasProtectedNoArg = item.getConstructors().stream()
					.anyMatch(constructor -> constructor.getRawParameterTypes().isEmpty()
						&& constructor.getModifiers().contains(JavaModifier.PROTECTED));
				boolean hasPublicNoArg = item.getConstructors().stream()
					.anyMatch(constructor -> constructor.getRawParameterTypes().isEmpty()
						&& constructor.getModifiers().contains(JavaModifier.PUBLIC));
				if (!hasProtectedNoArg || hasPublicNoArg) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " must declare a protected (and not public) no-arg constructor"
					));
				}
			}
		});

	// Rule 23
	@ArchTest
	static final ArchRule allInstanceFieldsMustBePrivate = fields()
		.that().areDeclaredInClassesThat().resideOutsideOfPackages("..jooq..", "..proto..")
		.and().areNotStatic()
		.and().doNotHaveModifier(JavaModifier.SYNTHETIC)
		.should().bePrivate()
		.because("Every object must encapsulate its state strictly via private fields and receive collaborators through constructor injection");

	// =========================================================================
	// Rules 24-37: Strict DDD + JPA (Persistable/@Version/@Immutable) + jOOQ CQRS
	// =========================================================================

	// Rule 24
	@ArchTest
	static final ArchRule domainPackageMustNotDependOnJooqOrWeb = noClasses()
		.that().resideInAPackage("com.settlebook.api.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"org.jooq..",
			"com.settlebook.api.jooq..",
			"org.springframework.web.."
		)
		.because("Domain aggregate entities and Spring Data JPA repositories must stay decoupled from jOOQ projections and HTTP web layers");

	// Rule 25
	@ArchTest
	static final ArchRule controllersMustNeverReferenceJpaEntities = noClasses()
		.that().areAnnotatedWith(RestController.class)
		.should().dependOnClassesThat().areAnnotatedWith(Entity.class)
		.because("Controllers must exchange immutable DTO records rather than exposing JPA entities");

	// Rule 26
	@ArchTest
	static final ArchRule assignedIdJpaEntitiesMustImplementPersistable = classes()
		.that().areAnnotatedWith(Entity.class)
		.should().beAssignableTo(Persistable.class)
		.because("Assigned-ID JPA entities must implement Persistable so Spring Data save() emits INSERT without an extra SELECT-before-INSERT round-trip");

	// Rule 27
	@ArchTest
	static final ArchRule jpaEntitiesAndEmbeddablesMustDeclareEqualsAndHashCode = classes()
		.that().areAnnotatedWith(Entity.class)
		.or().areAnnotatedWith(Embeddable.class)
		.should(new ArchCondition<>("override equals(Object) and hashCode() outside java.lang.Object") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				boolean hasEquals = item.getAllMethods().stream()
					.anyMatch(method -> method.getName().equals("equals")
						&& method.getRawParameterTypes().size() == 1
						&& method.getRawParameterTypes().get(0).isEquivalentTo(Object.class)
						&& !method.getOwner().isEquivalentTo(Object.class));
				boolean hasHashCode = item.getAllMethods().stream()
					.anyMatch(method -> method.getName().equals("hashCode")
						&& method.getRawParameterTypes().isEmpty()
						&& !method.getOwner().isEquivalentTo(Object.class));
				if (!hasEquals || !hasHashCode) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " must inherit or declare proxy-safe equals(Object) and hashCode()"
					));
				}
			}
		});

	// Rule 28
	@ArchTest
	static final ArchRule jpaEntitiesMustNotUseOrdinalEnumMapping = fields()
		.that().areDeclaredInClassesThat().areAnnotatedWith(Entity.class)
		.and().areAnnotatedWith(Enumerated.class)
		.should(new ArchCondition<>("use EnumType.STRING rather than fragile EnumType.ORDINAL") {
			@Override
			public void check(JavaField field, ConditionEvents events) {
				if (field.getAnnotationOfType(Enumerated.class).value() != EnumType.STRING) {
					events.add(SimpleConditionEvent.violated(
						field,
						field.getFullName() + " uses EnumType.ORDINAL; switch to EnumType.STRING"
					));
				}
			}
		})
		.allowEmptyShould(true);

	// Rule 29
	@ArchTest
	static final ArchRule appendOnlyJpaEntitiesMustDeclareHibernateImmutable = classes()
		.that().areAnnotatedWith(Entity.class)
		.should(new ArchCondition<>("declare @org.hibernate.annotations.Immutable when all mapped columns are updatable=false") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				List<JavaField> columnFields = item.getFields().stream()
					.filter(field -> field.isAnnotatedWith(Column.class))
					.toList();
				if (!columnFields.isEmpty()
					&& columnFields.stream().allMatch(field -> !field.getAnnotationOfType(Column.class).updatable())
					&& !item.isAnnotatedWith(Immutable.class)) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " has only updatable=false columns and must declare @Immutable to skip Hibernate dirty checking"
					));
				}
			}
		});

	// Rule 30
	@ArchTest
	static final ArchRule mutableJpaEntitiesMustDeclareOptimisticVersion = classes()
		.that().areAnnotatedWith(Entity.class)
		.and().areNotAnnotatedWith(Immutable.class)
		.and().areNotAssignableTo(DailyStoreSettlementEntity.class)
		.should(new ArchCondition<>("declare a @Version field for optimistic locking") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				boolean hasVersion = item.getAllFields().stream()
					.anyMatch(field -> field.isAnnotatedWith(Version.class));
				if (!hasVersion) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " is a mutable @Entity and must declare a @Version field"
					));
				}
			}
		});

	// Rule 31
	@ArchTest
	static final ArchRule onlyTenantTransactionExecutorMayUseJdbcTemplate = noClasses()
		.that().areNotAssignableTo(JdbcTenantTransactionExecutor.class)
		.and().resideOutsideOfPackages("..jooq..", "..proto..")
		.should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class)
		.because("Only JdbcTenantTransactionExecutor may invoke JdbcTemplate (for PostgreSQL set_config/advisory lock plumbing)");

	// Rule 32
	@ArchTest
	static final ArchRule jpaRepositoriesMustNotUseNativeSqlQueries = methods()
		.that().areDeclaredInClassesThat().areAssignableTo(org.springframework.data.repository.Repository.class)
		.and().areAnnotatedWith(Query.class)
		.should(new ArchCondition<>("use type-safe JPQL instead of nativeQuery=true") {
			@Override
			public void check(JavaMethod method, ConditionEvents events) {
				if (method.getAnnotationOfType(Query.class).nativeQuery()) {
					events.add(SimpleConditionEvent.violated(
						method,
						method.getFullName() + " uses @Query(nativeQuery = true); use JPQL or a jOOQ repository adapter"
					));
				}
			}
		});

	// Rule 33
	@ArchTest
	static final ArchRule modifyingJpaQueriesMustSetClearAndFlushAutomatically = methods()
		.that().areAnnotatedWith(Modifying.class)
		.should(new ArchCondition<>("set clearAutomatically=true and flushAutomatically=true to keep Hibernate L1 cache coherent") {
			@Override
			public void check(JavaMethod method, ConditionEvents events) {
				Modifying modifyingAnnotation = method.getAnnotationOfType(Modifying.class);
				if (!modifyingAnnotation.clearAutomatically() || !modifyingAnnotation.flushAutomatically()) {
					events.add(SimpleConditionEvent.violated(
						method,
						method.getFullName() + " must declare @Modifying(clearAutomatically = true, flushAutomatically = true)"
					));
				}
			}
		});

	// Rule 34
	@ArchTest
	static final ArchRule jooqMustNotUseRawSqlStringFragments = classes()
		.that().resideOutsideOfPackages("..jooq..", "..proto..")
		.should(new ArchCondition<>("never call raw SQL string helpers DSL.sql / DSL.field(String) / DSL.condition(String) / DSLContext.fetch(String)") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				for (JavaCall<?> call : item.getAccessesFromSelf().stream()
					.filter(JavaCall.class::isInstance)
					.map(JavaCall.class::cast)
					.toList()) {
					String owner = call.getTargetOwner().getName();
					String name = call.getName();
					List<JavaClass> paramTypes = call.getTarget().getRawParameterTypes();
					boolean firstParamIsString = !paramTypes.isEmpty() && paramTypes.getFirst().isEquivalentTo(String.class);
					if (owner.equals(DSL.class.getName())
						&& (name.equals("sql") || (firstParamIsString && (name.equals("field") || name.equals("condition"))))) {
						events.add(SimpleConditionEvent.violated(
							item,
							item.getFullName() + " calls raw jOOQ string helper " + owner + "." + name + " at line " + call.getLineNumber()
						));
					}
					if (owner.equals(DSLContext.class.getName())
						&& firstParamIsString
						&& (name.equals("fetch") || name.equals("fetchOne") || name.equals("execute") || name.equals("resultQuery"))) {
						events.add(SimpleConditionEvent.violated(
							item,
							item.getFullName() + " calls raw SQL string on DSLContext." + name + " at line " + call.getLineNumber()
						));
					}
				}
			}
		});

	// Rule 35
	@ArchTest
	static final ArchRule jooqDmlRestrictedToApprovedBulkAndProjectionAdapters = classes()
		.that().resideOutsideOfPackages("..jooq..", "..proto..")
		.should(new ArchCondition<>("depend on jOOQ DSLContext only inside explicitly approved infra repository adapters") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				boolean dependsOnDslContext = item.getDirectDependenciesFromSelf().stream()
					.anyMatch(dependency -> dependency.getTargetClass().isAssignableTo(DSLContext.class));
				if (dependsOnDslContext && !APPROVED_JOOQ_ADAPTERS.contains(item.getSimpleName())) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " depends on jOOQ DSLContext but is not in APPROVED_JOOQ_ADAPTERS"
					));
				}
			}
		})
		.because("jOOQ DSLContext access must stay strictly allowlisted to approved bulk, read-model, and projection infra adapters");

	// Rule 36
	@ArchTest
	static final ArchRule allWorkersFiltersAndServicesMustNotTouchDslOrEntityManager = noClasses()
		.that().haveSimpleNameEndingWith("Service")
		.or().haveSimpleNameEndingWith("Worker")
		.or().haveSimpleNameEndingWith("Listener")
		.or().haveSimpleNameEndingWith("Seeder")
		.or().haveSimpleNameEndingWith("Filter")
		.or().resideInAPackage("com.settlebook.api.*.application..")
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class)
		.orShould().dependOnClassesThat().areAssignableTo(EntityManager.class)
		.orShould().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class);

	// Rule 37
	@ArchTest
	static final ArchRule servletFiltersMustNotInjectSpringDataRepositoriesDirectly = noClasses()
		.that().haveSimpleNameEndingWith("Filter")
		.should().dependOnClassesThat().areAssignableTo(org.springframework.data.repository.Repository.class)
		.because("Servlet filters must delegate credential lookups to transactional application services (e.g. WebhookCredentialResolver)");

	// =========================================================================
	// Rules 38-43: Modular Monolith 4-Bounded-Context Boundaries (ADR-0005)
	// =========================================================================

	// Rule 38
	@ArchTest
	static final ArchRule growthAndExperimentationMustNotDependOnSettlementCoreOrOps = noClasses()
		.that().resideInAPackage("..analytics..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"..settlement..",
			"..ingestion..",
			"..order..",
			"..accounting..",
			"..reconciliation..",
			"..voucher..",
			"..outbox..",
			"..admin..",
			"..experiment..",
			"..maintenance.."
		)
		.because("Growth & Experimentation (analytics) must remain decoupled from Settlement Core and Admin/Lab modules (ADR-0005)");

	// Rule 39
	@ArchTest
	static final ArchRule settlementCoreMustNotDependOnGrowthOrExperimentLab = noClasses()
		.that().resideInAnyPackage(
			"..settlement..",
			"..ingestion..",
			"..order..",
			"..accounting..",
			"..reconciliation..",
			"..voucher..",
			"..outbox.."
		)
		.should().dependOnClassesThat().resideInAnyPackage("..analytics..", "..experiment..")
		.because("Settlement Core must never depend on UX analytics or engineering experiment modules (ADR-0005)");

	// Rule 40
	@ArchTest
	static final ArchRule identityAndTenantMustNotDependOnGrowthOrExperimentLab = noClasses()
		.that().resideInAnyPackage("..security..", "..admin..", "..tenancy..", "..feature..")
		.should().dependOnClassesThat().resideInAnyPackage("..analytics..", "..experiment..")
		.because("Identity & Tenant context communicates with Growth & Experimentation exclusively via ports and pure kernel events (ADR-0005)");

	// Rule 41
	@ArchTest
	static final ArchRule auditContextMustRemainLeafServiceWithoutBusinessContextDependencies = noClasses()
		.that().resideInAPackage("..audit..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"..settlement..",
			"..ingestion..",
			"..order..",
			"..accounting..",
			"..reconciliation..",
			"..voucher..",
			"..outbox..",
			"..analytics..",
			"..experiment..",
			"..admin.."
		)
		.because("Security Audit is a cross-cutting leaf service and must not depend on upstream business contexts (ADR-0005)");

	// Rule 42
	@ArchTest
	static final ArchRule kernelDomainEventsMustBeImmutableRecordsWithZeroFrameworkDependencies = classes()
		.that().resideInAPackage("..kernel.event..")
		.should().beRecords()
		.andShould().onlyDependOnClassesThat().resideInAnyPackage("java..", "com.settlebook.api.kernel..")
		.because("Cross-context domain events in kernel.event must be pure Java immutable records (ADR-0005)");

	// Rule 43
	@ArchTest
	static final ArchRule growthAndExperimentationMustOnlyAccessOwnAnalyticsPersistence = noClasses()
		.that().resideInAPackage("..analytics..")
		.should().dependOnClassesThat(
			JavaClass.Predicates.resideInAPackage("com.settlebook.api.domain..")
				.and(DescribedPredicate.not(JavaClass.Predicates.assignableTo(AssignedIdEntity.class)))
		)
		.because("Growth & Experimentation (analytics) owns its persistence under analytics.infra.persistence and must never touch shared domain.* business entities (ADR-0005)");

	// =========================================================================
	// Rules 44-45: End-to-End Financial Caching Safety Boundaries (ADR-0007)
	// =========================================================================

	// Rule 44
	@ArchTest
	static final ArchRule openFinancialServicesMustNeverUseApplicationCache = noClasses()
		.that().areAssignableTo(OrderService.class)
		.or().haveSimpleName("OrderPartialRefundService")
		.or().areAssignableTo(DeliveryEventIngestionService.class)
		.or().haveSimpleName("CompletedOrderIngestionHandler")
		.or().haveSimpleName("CancelledOrderIngestionHandler")
		.or().areAssignableTo(ReconciliationService.class)
		.or().areAssignableTo(AccountingPeriodService.class)
		.or().areAssignableTo(ManualAdjustmentService.class)
		.or().areAssignableTo(VoucherDispatchService.class)
		.or().haveSimpleName("DailyStoreBatchVoucherService")
		.or().areAssignableTo(SettlementReportService.class)
		.should().dependOnClassesThat().areAssignableTo(TwoTierCacheService.class)
		.orShould().dependOnClassesThat().areAssignableTo(LocalCacheStore.class)
		.orShould().dependOnClassesThat().areAssignableTo(SharedKeyValueCachePort.class)
		.orShould().dependOnClassesThat().areAssignableTo(CacheManager.class)
		.orShould().dependOnClassesThat().areAssignableTo(Cacheable.class)
		.orShould().dependOnClassesThat().areAssignableTo(CachePut.class)
		.orShould().dependOnClassesThat().areAssignableTo(CacheEvict.class)
		.orShould().dependOnClassesThat().areAssignableTo(Caching.class)
		.because("Open financial ledger, order, refund, ingestion, reconciliation, accounting period, and voucher services must never cache mutable financial data (ADR-0007)");

	// Rule 45
	@ArchTest
	static final ArchRule cachingPackageMustRemainLeafInfrastructure = noClasses()
		.that().resideInAPackage("com.settlebook.api.caching..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"com.settlebook.api.settlement..",
			"com.settlebook.api.ingestion..",
			"com.settlebook.api.order..",
			"com.settlebook.api.accounting..",
			"com.settlebook.api.reconciliation..",
			"com.settlebook.api.voucher..",
			"com.settlebook.api.outbox..",
			"com.settlebook.api.analytics..",
			"com.settlebook.api.experiment..",
			"com.settlebook.api.admin..",
			"com.settlebook.api.security.."
		)
		.because("Caching infrastructure must remain a pure leaf package with zero upward dependencies on business contexts (ADR-0007)");

	// =========================================================================
	// Rules 46-54: Strict Uniform DDD-1 Package Layering, DIP & Cognitive Budgets (ADR-0008)
	// =========================================================================

	// Rule 46
	@ArchTest
	static final ArchRule moduleDomainLayersMustStayPureAndEnforceDependencyInversion = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"com.settlebook.api.*.api..",
			"com.settlebook.api.*.application..",
			"com.settlebook.api.*.infra..",
			"com.settlebook.api.domain..",
			"jakarta.persistence..",
			"jakarta.validation..",
			"io.swagger..",
			"org.jooq..",
			"org.springframework.web..",
			"org.springframework.data..",
			"org.springframework.jdbc..",
			"org.springframework.stereotype..",
			"org.springframework.beans..",
			"tools.jackson..",
			"dev.openfeature.."
		)
		.because("Module-internal domain packages must stay pure Java with zero framework, serialization, validation, OpenAPI, or persistence dependencies (ADR-0008)");

	// Rule 47
	@ArchTest
	static final ArchRule crossModuleInfrastructureAdaptersMustRemainEncapsulated = classes()
		.that().resideInAPackage("com.settlebook.api..")
		.and().resideOutsideOfPackages("com.settlebook.api.config..", "..jooq..", "..proto..")
		.should(new ArchCondition<>("never depend on another module's internal infra package") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				String sourceModule = extractTopLevelModule(item.getPackageName());
				if (sourceModule == null) {
					return;
				}
				for (var dependency : item.getDirectDependenciesFromSelf()) {
					String targetPkg = dependency.getTargetClass().getPackageName();
					if (!targetPkg.contains(".infra")) {
						continue;
					}
					String targetModule = extractTopLevelModule(targetPkg);
					if (targetModule != null && !targetModule.equals(sourceModule)) {
						events.add(SimpleConditionEvent.violated(
							item,
							item.getFullName() + " in module '" + sourceModule
								+ "' illegally depends on infra type " + dependency.getTargetClass().getFullName()
								+ " in module '" + targetModule + "'"
						));
					}
				}
			}
		})
		.because("Each module's infra adapters (jOOQ repositories, external HTTP/gRPC/Valkey clients, filters) must stay private to that module (ADR-0008)");

	// Rule 48
	@ArchTest
	static final ArchRule apiAndInfraLayersMustNotDependDirectlyOnEachOther = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.api..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.api.*.infra..")
		.because("Presentation api controllers must route through application services rather than directly invoking infra adapters (ADR-0008)");

	// Rule 49
	@ArchTest
	static final ArchRule infraAdaptersMustNotDependOnPresentationApiLayer = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.infra..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.api.*.api..")
		.because("Infrastructure adapters must never depend upward on HTTP presentation controllers (ADR-0008)");

	// Rule 50
	@ArchTest
	static final ArchRule moduleApplicationLayersMustNotDependOnTransportServletCryptoOrSdkInfra = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.application..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"jakarta.servlet..",
			"org.springframework.web.context..",
			"com.google.cloud.spring.pubsub..",
			"javax.crypto..",
			"com.github.benmanes.caffeine.."
		)
		.orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.web.client.RestClient")
		.orShould().dependOnClassesThat().haveFullyQualifiedName("dev.openfeature.sdk.FeatureProvider")
		.orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.security.oauth2.jwt.JwtEncoder")
		.because("Application services must delegate servlet, HTTP client, Pub/Sub, crypto, local cache, OpenFeature SPI, and JWT encoding to infra ports (ADR-0008)");

	// Rule 51
	@ArchTest
	static void sourceImportsMustRespectCrossModuleInfraAndDomainBoundaries(JavaClasses importedClasses) throws IOException {
		assertThat(importedClasses).isNotEmpty();
		Path sourceRoot = Path.of("src/main/java/com/settlebook/api");
		assertThat(sourceRoot).exists();
		List<String> violations = new ArrayList<>();
		try (Stream<Path> javaFiles = Files.walk(sourceRoot)) {
			for (Path javaFile : javaFiles.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
				collectSourceImportViolations(sourceRoot, javaFile, violations);
			}
		}
		assertThat(violations)
			.as("Source-level import scan must catch compile-time constant inlining bypasses across infra and domain boundaries")
			.isEmpty();
	}

	// Rule 52
	@ArchTest
	static final ArchRule springServiceAndControllerConstructorsMustStayBounded = classes()
		.that().areAnnotatedWith(Service.class)
		.or().areAnnotatedWith(RestController.class)
		.should(new ArchCondition<>("keep every constructor at or below " + MAX_SPRING_BEAN_CONSTRUCTOR_PARAMETERS + " parameters") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				for (JavaConstructor constructor : item.getConstructors()) {
					int parameterCount = constructor.getRawParameterTypes().size();
					if (parameterCount > MAX_SPRING_BEAN_CONSTRUCTOR_PARAMETERS) {
						events.add(SimpleConditionEvent.violated(
							item,
							item.getFullName() + " constructor has " + parameterCount
								+ " parameters (max " + MAX_SPRING_BEAN_CONSTRUCTOR_PARAMETERS + ")"
						));
					}
				}
			}
		})
		.because("Bounded constructor dependency counts prevent god-service sprawl and preserve cognitive readability (ADR-0008)");

	// Rule 53
	@ArchTest
	static void everyBusinessModuleMustDeclareUniformDddLayersWithZeroFlatClasses(JavaClasses importedClasses) throws IOException {
		assertThat(importedClasses).isNotEmpty();
		Path sourceRoot = Path.of("src/main/java/com/settlebook/api");
		assertThat(sourceRoot).exists();
		List<String> violations = new ArrayList<>();
		try (Stream<Path> entries = Files.list(sourceRoot)) {
			for (Path moduleDirectory : entries.filter(Files::isDirectory).sorted().toList()) {
				String moduleName = moduleDirectory.getFileName().toString();
				if (!NON_BUSINESS_TOP_LEVEL_PACKAGES.contains(moduleName)) {
					validateUniformModuleLayers(moduleName, moduleDirectory, violations);
				}
			}
		}
		assertThat(violations)
			.as("Every business module regardless of file count must declare application/domain/infra layers with zero flat root files")
			.isEmpty();
	}

	// Rule 54
	@ArchTest
	static final ArchRule moduleApplicationLayersMustNotDependOnApiControllers = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.application..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.api.*.api..")
		.because("Application services must never depend upward on HTTP presentation controllers or API request/response types (ADR-0008)");

	private static void validateUniformModuleLayers(String moduleName, Path moduleDirectory, List<String> violations) throws IOException {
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

	private static void collectSourceImportViolations(Path sourceRoot, Path javaFile, List<String> violations) throws IOException {
		Path relative = sourceRoot.relativize(javaFile);
		if (relative.getNameCount() < 2) {
			return;
		}
		String sourceModule = relative.getName(0).toString();
		if (Set.of("config", "jooq", "proto", "domain", "kernel").contains(sourceModule)) {
			return;
		}
		String sourceLayer = relative.getNameCount() >= 3 ? relative.getName(1).toString() : "";
		List<String> lines = Files.readAllLines(javaFile);
		for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
			String trimmed = lines.get(lineIndex).trim();
			if (!trimmed.startsWith("import ")) {
				continue;
			}
			checkSingleSourceImport(relative, lineIndex + 1, sourceModule, sourceLayer, trimmed, violations);
		}
	}

	private static void checkSingleSourceImport(
		Path relative,
		int lineNumber,
		String sourceModule,
		String sourceLayer,
		String importLine,
		List<String> violations
	) {
		Matcher infraMatcher = INFRA_IMPORT_PATTERN.matcher(importLine);
		if (infraMatcher.find()) {
			String targetModule = infraMatcher.group(1);
			if (!targetModule.equals(sourceModule)) {
				violations.add(relative + ":" + lineNumber + " cross-module infra import: " + importLine);
			} else if ("api".equals(sourceLayer)) {
				violations.add(relative + ":" + lineNumber + " api->infra import: " + importLine);
			}
		}
		if ("domain".equals(sourceLayer)) {
			for (String forbiddenPrefix : FORBIDDEN_MODULE_DOMAIN_IMPORT_PREFIXES) {
				if (importLine.contains(forbiddenPrefix)) {
					violations.add(relative + ":" + lineNumber + " impure module domain import: " + importLine);
				}
			}
		}
	}

	private static String extractTopLevelModule(String packageName) {
		String prefix = "com.settlebook.api.";
		if (!packageName.startsWith(prefix)) {
			return null;
		}
		String remainder = packageName.substring(prefix.length());
		int dot = remainder.indexOf('.');
		return dot < 0 ? remainder : remainder.substring(0, dot);
	}
}
