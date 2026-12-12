package com.arkaa.compact;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.arkaa", importOptions = ImportOption.DoNotIncludeTests.class)
class LayerTest {

  @ArchTest
  static final ArchRule DOMAIN_USES_ONLY_DOMAIN_JDK_AND_SHARED_KERNEL =
      noClasses()
          .that()
          .resideInAPackage("..domain..")
          .should()
          .dependOnClassesThat()
          .resideOutsideOfPackages("java..", "com.arkaa.kernel..", "..domain..")
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule APPLICATION_DOES_NOT_USE_ADAPTERS =
      noClasses()
          .that()
          .resideInAPackage("..application..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..adapter..")
          .allowEmptyShould(true);

  // The reactor architecture suite checks the service adapters included in the image.
  @ArchTest
  static final ArchRule ADAPTERS_DO_NOT_REACH_INTO_DOMAIN =
      noClasses()
          .that()
          .resideInAPackage("com.arkaa.compact..adapter..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..domain..")
          .allowEmptyShould(true);
}
