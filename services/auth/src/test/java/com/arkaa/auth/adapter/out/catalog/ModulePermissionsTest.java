package com.arkaa.auth.adapter.out.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import org.junit.jupiter.api.Test;

class ModulePermissionsTest {
  @Test
  void loadsUniqueCodesDeclaredByTheModule() {
    assertEquals(
        Set.of("TEN.ORG.VIEW", "TEN.ORG.EDIT"),
        ModulePermissions.read(
            "code: TEN\npermissions: [TEN.ORG.VIEW, TEN.ORG.EDIT, TEN.ORG.VIEW]"));
    assertEquals(Set.of(), ModulePermissions.read("code: TEN\npermissions: []"));
  }

  @Test
  void refusesForeignOrPlatformGrantsInATenantCatalog() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ModulePermissions.read("code: TEN\npermissions: [IAM.ROLE.EDIT]"));
    assertThrows(
        IllegalArgumentException.class,
        () -> ModulePermissions.read("code: SA\npermissions: [SA.USERS.VIEW]"));
  }
}
