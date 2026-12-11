package com.arkaa.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.PackageMatchers;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.time.Instant;
import java.time.LocalDate;

@AnalyzeClasses(packages = "com.arkaa", importOptions = ImportOption.DoNotIncludeTests.class)
class DomainLayerTest {

  @ArchTest
  static final ArchRule DOMAIN_USES_ONLY_ITS_OWN_DOMAIN_JDK_AND_SHARED_KERNEL =
      classes()
          .that()
          .resideInAPackage("com.arkaa..domain..")
          .should(
              new ArchCondition<JavaClass>("use only its own domain, JDK and shared kernel") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                  String module = type.getPackageName().split("\\.domain(?:\\.|$)", 2)[0];
                  var allowed =
                      PackageMatchers.of(module + ".domain..", "java..", "com.arkaa.kernel..");
                  for (var dependency : type.getDirectDependenciesFromSelf()) {
                    if (!allowed.test(dependency.getTargetClass().getPackageName())) {
                      events.add(SimpleConditionEvent.violated(type, dependency.getDescription()));
                    }
                  }
                }
              });

  @ArchTest
  static final ArchRule APPLICATION_DOES_NOT_DEPEND_ON_WEB_OR_PERSISTENCE =
      noClasses()
          .that()
          .resideInAPackage("com.arkaa..application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "jakarta.persistence..",
              "jakarta.servlet..",
              "org.springframework.web..",
              "org.springframework.data.jpa..",
              "org.springframework.jdbc..",
              "com.arkaa..adapter..",
              "com.arkaa..infrastructure..");

  @ArchTest
  static final ArchRule CONTROLLERS_DO_NOT_ACCESS_PERSISTENCE =
      noClasses()
          .that()
          .resideInAnyPackage("com.arkaa..adapter.in.web..", "com.arkaa..api..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "jakarta.persistence..", "org.springframework.data.jpa..",
              "org.springframework.jdbc..", "com.arkaa..persistence..");

  @ArchTest
  static final ArchRule SERVICE_PACKAGES_HAVE_NO_CYCLES =
      slices().matching("com.arkaa.(*)..").should().beFreeOfCycles();

  @ArchTest
  static final ArchRule SERVICES_DO_NOT_READ_WALL_CLOCK_INSTANTS_DIRECTLY =
      noClasses()
          .that()
          .resideOutsideOfPackages("com.arkaa.platform..", "com.arkaa.kernel..")
          .should()
          .callMethod(Instant.class, "now");

  @ArchTest
  static final ArchRule SERVICES_DO_NOT_READ_WALL_CLOCK_DATES_DIRECTLY =
      noClasses()
          .that()
          .resideOutsideOfPackages("com.arkaa.platform..", "com.arkaa.kernel..")
          .should()
          .callMethod(LocalDate.class, "now");

  @ArchTest
  static final ArchRule SERVICES_USE_CONSTRUCTOR_INJECTION =
      noFields().should().beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired");

  @ArchTest
  static final ArchRule CONTROLLER_CLASSES_DO_NOT_OPEN_TRANSACTIONS =
      noClasses()
          .that()
          .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
          .should()
          .beAnnotatedWith("org.springframework.transaction.annotation.Transactional");

  @ArchTest
  static final ArchRule CONTROLLER_METHODS_DO_NOT_OPEN_TRANSACTIONS =
      noMethods()
          .that()
          .areDeclaredInClassesThat()
          .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
          .should()
          .beAnnotatedWith("org.springframework.transaction.annotation.Transactional");
}
