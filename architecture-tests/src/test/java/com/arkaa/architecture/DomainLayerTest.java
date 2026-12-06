package com.arkaa.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.PackageMatchers;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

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
}
