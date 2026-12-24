// ---
// title: settlebook-api/test/ArchitectureBoundaryTest
// description: '계층 경계·순수 공유 커널·DDD+JPA+jOOQ 책임 분리·모듈러 모놀리스 4개 컨텍스트 경계·DDD 의존성 역전·보안·무순환을 강제하는 ArchUnit 49규칙 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 정산 코어·공유 커널·풍부한 도메인 모델의 순수성, DDD+JPA(단건 쓰기·Persistable·@Version·@Immutable)+jOOQ(대량 대사/집합 쿼리·원시 SQL 문자열 금지) 경계,
//   응용 서비스/워커/필터의 jOOQ·EntityManager·JdbcTemplate 우회 차단, 컨트롤러의 JPA 엔티티 누출 차단,
//   부동소수점 화폐 금지, 보호 API @PreAuthorize 필수와 모듈 순환 의존을 빌드 시점에 자동 강제한다.
// [동작] 준비: @AnalyzeClasses로 com.settlebook.api 운영 바이트코드 전체 스캔 →
//   실행: 43개 @ArchTest 규칙 평가 →
//   단언: 모든 아키텍처·영속성·보안 불변식 위반 0건 확인.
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

import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.domain.settlement.DailyStoreSettlementEntity;
import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.domain.ReconciliationSnapshot;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.security.api.AuthController;
import com.settlebook.api.security.api.JwksController;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import com.settlebook.api.voucher.infra.AccountingErpClient;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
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
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import org.hibernate.annotations.Immutable;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.cache.annotation.Cacheable;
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
 * Automated ArchUnit 43-rule architectural guardrail enforcing DDD, JPA (Persistable/@Version/@Immutable),
 * jOOQ CQRS boundaries, Modular Monolith 4-context isolation, pure settlement core, zero floating-point money, and security invariants.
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
		.that().resideInAnyPackage("..settlement.domain.engine..", "..settlement.domain.rule..")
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
		.that().areDeclaredInClassesThat().resideInAnyPackage("..kernel..", "..settlement.domain..", "..domain..", "..order..")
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
			"com.settlebook.api.settlement.application..",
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

	// =========================================================================
	// Rules 24-36: Strict DDD + JPA (Persistable/@Version/@Immutable) + jOOQ CQRS
	// =========================================================================

	@ArchTest
	static final ArchRule domainPackageMustNotDependOnJooqOrWeb = noClasses()
		.that().resideInAPackage("com.settlebook.api.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"org.jooq..",
			"com.settlebook.api.jooq..",
			"org.springframework.web.."
		)
		.because("Domain aggregate entities and Spring Data JPA repositories must stay decoupled from jOOQ projections and HTTP web layers");

	@ArchTest
	static final ArchRule controllersMustNeverReferenceJpaEntities = noClasses()
		.that().areAnnotatedWith(RestController.class)
		.should().dependOnClassesThat().areAnnotatedWith(Entity.class)
		.because("Controllers must exchange immutable DTO records rather than exposing JPA entities");

	@ArchTest
	static final ArchRule assignedIdJpaEntitiesMustImplementPersistable = classes()
		.that().areAnnotatedWith(Entity.class)
		.should().beAssignableTo(Persistable.class)
		.because("Assigned-ID JPA entities must implement Persistable so Spring Data save() emits INSERT without an extra SELECT-before-INSERT round-trip");

	@ArchTest
	static final ArchRule jpaEntitiesAndEmbeddablesMustDeclareEqualsAndHashCode = classes()
		.that().areAnnotatedWith(Entity.class)
		.or().areAnnotatedWith(Embeddable.class)
		.should(new ArchCondition<>("override equals(Object) and hashCode() outside java.lang.Object") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				boolean hasEquals = item.getAllMethods().stream()
					.anyMatch(m -> m.getName().equals("equals")
						&& m.getRawParameterTypes().size() == 1
						&& m.getRawParameterTypes().get(0).isEquivalentTo(Object.class)
						&& !m.getOwner().isEquivalentTo(Object.class));
				boolean hasHashCode = item.getAllMethods().stream()
					.anyMatch(m -> m.getName().equals("hashCode")
						&& m.getRawParameterTypes().isEmpty()
						&& !m.getOwner().isEquivalentTo(Object.class));
				if (!hasEquals || !hasHashCode) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " must inherit or declare proxy-safe equals(Object) and hashCode()"
					));
				}
			}
		});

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

	@ArchTest
	static final ArchRule appendOnlyJpaEntitiesMustDeclareHibernateImmutable = classes()
		.that().areAnnotatedWith(Entity.class)
		.should(new ArchCondition<>("declare @org.hibernate.annotations.Immutable when all mapped columns are updatable=false") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				List<JavaField> columnFields = item.getFields().stream()
					.filter(f -> f.isAnnotatedWith(Column.class))
					.toList();
				if (!columnFields.isEmpty()
					&& columnFields.stream().allMatch(f -> !f.getAnnotationOfType(Column.class).updatable())
					&& !item.isAnnotatedWith(Immutable.class)) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " has only updatable=false columns and must declare @Immutable to skip Hibernate dirty checking"
					));
				}
			}
		});

	@ArchTest
	static final ArchRule mutableJpaEntitiesMustDeclareOptimisticVersion = classes()
		.that().areAnnotatedWith(Entity.class)
		.and().areNotAnnotatedWith(Immutable.class)
		.and().areNotAssignableTo(DailyStoreSettlementEntity.class)
		.should(new ArchCondition<>("declare a @Version field for optimistic locking") {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				boolean hasVersion = item.getAllFields().stream()
					.anyMatch(f -> f.isAnnotatedWith(Version.class));
				if (!hasVersion) {
					events.add(SimpleConditionEvent.violated(
						item,
						item.getFullName() + " is a mutable @Entity and must declare a @Version field"
					));
				}
			}
		});

	@ArchTest
	static final ArchRule onlyTenantTransactionExecutorMayUseJdbcTemplate = noClasses()
		.that().areNotAssignableTo(TenantTransactionExecutor.class)
		.and().resideOutsideOfPackages("..jooq..", "..proto..")
		.should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class)
		.because("Only TenantTransactionExecutor may invoke JdbcTemplate (for PostgreSQL set_config/advisory lock plumbing)");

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

	@ArchTest
	static final ArchRule modifyingJpaQueriesMustSetClearAndFlushAutomatically = methods()
		.that().areAnnotatedWith(Modifying.class)
		.should(new ArchCondition<>("set clearAutomatically=true and flushAutomatically=true to keep Hibernate L1 cache coherent") {
			@Override
			public void check(JavaMethod method, ConditionEvents events) {
				Modifying mod = method.getAnnotationOfType(Modifying.class);
				if (!mod.clearAutomatically() || !mod.flushAutomatically()) {
					events.add(SimpleConditionEvent.violated(
						method,
						method.getFullName() + " must declare @Modifying(clearAutomatically = true, flushAutomatically = true)"
					));
				}
			}
		});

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

	@ArchTest
	static final ArchRule jooqDmlRestrictedToApprovedBulkAndProjectionAdapters = noClasses()
		.that().haveSimpleName("LedgerPostingRepository")
		.or().haveSimpleName("AccountingAdjustmentRepository")
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class)
		.because("Single-aggregate ledger and accounting adjustment write adapters must remain pure Spring Data JPA");

	@ArchTest
	static final ArchRule allWorkersFiltersAndServicesMustNotTouchDslOrEntityManager = noClasses()
		.that().haveSimpleNameEndingWith("Service")
		.or().haveSimpleNameEndingWith("Worker")
		.or().haveSimpleNameEndingWith("Listener")
		.or().haveSimpleNameEndingWith("Seeder")
		.or().haveSimpleNameEndingWith("Filter")
		.and().areNotAssignableTo(TenantTransactionExecutor.class)
		.should().dependOnClassesThat().areAssignableTo(DSLContext.class)
		.orShould().dependOnClassesThat().areAssignableTo(EntityManager.class)
		.orShould().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
		.orShould().dependOnClassesThat().areAssignableTo(NamedParameterJdbcTemplate.class);

	@ArchTest
	static final ArchRule servletFiltersMustNotInjectSpringDataRepositoriesDirectly = noClasses()
		.that().haveSimpleNameEndingWith("Filter")
		.should().dependOnClassesThat().areAssignableTo(org.springframework.data.repository.Repository.class)
		.because("Servlet filters must delegate credential lookups to transactional application services (e.g. WebhookCredentialResolver)");

	// =========================================================================
	// Rules 38-43: Modular Monolith 4-Bounded-Context Boundaries (ADR-0005)
	// =========================================================================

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

	@ArchTest
	static final ArchRule identityAndTenantMustNotDependOnGrowthOrExperimentLab = noClasses()
		.that().resideInAnyPackage("..security..", "..admin..", "..tenancy..", "..feature..")
		.should().dependOnClassesThat().resideInAnyPackage("..analytics..", "..experiment..")
		.because("Identity & Tenant context communicates with Growth & Experimentation exclusively via ports and pure kernel events (ADR-0005)");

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

	@ArchTest
	static final ArchRule kernelDomainEventsMustBeImmutableRecordsWithZeroFrameworkDependencies = classes()
		.that().resideInAPackage("..kernel.event..")
		.should().beRecords()
		.andShould().onlyDependOnClassesThat().resideInAnyPackage("java..", "com.settlebook.api.kernel..")
		.because("Cross-context domain events in kernel.event must be pure Java immutable records (ADR-0005)");

	@ArchTest
	static final ArchRule growthAndExperimentationMustOnlyAccessOwnAnalyticsPersistence = noClasses()
		.that().resideInAPackage("..analytics..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"..domain.tenant..",
			"..domain.auth..",
			"..domain.settlement..",
			"..domain.ledger..",
			"..domain.order..",
			"..domain.voucher..",
			"..domain.outbox..",
			"..domain.audit.."
		)
		.because("Growth & Experimentation (analytics) must access only domain.analytics persistence and read tenant metadata through TenantDirectoryLookup (ADR-0005)");

	// =========================================================================
	// Rules 44-45: End-to-End Financial Caching Safety Boundaries (ADR-0007)
	// =========================================================================

	@ArchTest
	static final ArchRule openFinancialServicesMustNeverUseApplicationCache = noClasses()
		.that().areAssignableTo(OrderService.class)
		.or().areAssignableTo(DeliveryEventIngestionService.class)
		.or().areAssignableTo(ReconciliationService.class)
		.or().areAssignableTo(AccountingPeriodService.class)
		.or().areAssignableTo(VoucherDispatchService.class)
		.or().areAssignableTo(SettlementReportService.class)
		.should().dependOnClassesThat().areAssignableTo(TwoTierCacheService.class)
		.orShould().dependOnClassesThat().areAssignableTo(SharedKeyValueCachePort.class)
		.orShould().dependOnClassesThat().areAssignableTo(Cacheable.class)
		.because("Open financial ledger, order, reconciliation, accounting period, and voucher services must never cache mutable financial data (ADR-0007)");

	@ArchTest
	static final ArchRule cachingPackageMustRemainLeafInfrastructure = noClasses()
		.that().resideInAPackage("..caching..")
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
			"..admin..",
			"..security.."
		)
		.because("Caching infrastructure must remain a pure leaf package with zero upward dependencies on business contexts (ADR-0007)");

	// =========================================================================
	// Rules 46-48: DDD-1 Package Layering & Dependency Inversion (ADR-0008)
	// =========================================================================

	@ArchTest
	static final ArchRule moduleDomainLayersMustStayPureAndEnforceDependencyInversion = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.domain..")
		.should().dependOnClassesThat().resideInAnyPackage(
			"com.settlebook.api.*.api..",
			"com.settlebook.api.*.application..",
			"com.settlebook.api.*.infra..",
			"jakarta.persistence..",
			"org.jooq..",
			"org.springframework.web..",
			"org.springframework.data..",
			"org.springframework.jdbc.."
		)
		.because("Module-internal domain packages must depend on neither outer api/application/infra layers nor persistence/web frameworks (ADR-0008)");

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

	@ArchTest
	static final ArchRule apiAndInfraLayersMustNotDependDirectlyOnEachOther = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.api..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.api.*.infra..")
		.because("Presentation api controllers must route through application services rather than directly invoking infra adapters (ADR-0008)");

	@ArchTest
	static final ArchRule infraAdaptersMustNotDependOnPresentationApiLayer = noClasses()
		.that().resideInAPackage("com.settlebook.api.*.infra..")
		.should().dependOnClassesThat().resideInAPackage("com.settlebook.api.*.api..")
		.because("Infrastructure adapters must never depend upward on HTTP presentation controllers (ADR-0008)");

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
