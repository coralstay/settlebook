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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
