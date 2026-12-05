package com.arkaa.compact;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.modulith.core.ApplicationModules;

@SpringBootTest
class CompactApplicationTest {

  @Autowired private CompactApplication application;

  @Test
  void startsCompactApplication() {
    assertNotNull(application);
  }

  @Test
  void verifiesModuleBoundaries() {
    ApplicationModules.of(CompactApplication.class).verify();
  }
}
