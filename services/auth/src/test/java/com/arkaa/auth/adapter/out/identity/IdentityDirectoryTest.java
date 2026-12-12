package com.arkaa.auth.adapter.out.identity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityDirectoryTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID USER = new UUID(0, 2);
  private static final URI USERS =
      URI.create("https://identity.example.test/admin/realms/demo/users/");

  @Test
  void checksTheCurrentRecordThroughTheTenantsConfiguredDirectory() {
    var directory =
        new IdentityDirectory(
            Map.of(TENANT, USERS),
            (uri, tenant) -> {
              assertTrue(uri.equals(USERS.resolve(USER.toString())) && tenant.equals(TENANT));
              return new IdentityDirectory.Status(200, USER, true);
            });
    assertTrue(directory.enabled(TENANT, USER));
    assertThrows(IdentityUnavailable.class, () -> directory.enabled(new UUID(0, 3), USER));
  }

  @Test
  void deniesMissingAndDisabledAccounts() {
    assertFalse(directory(404, null, false).enabled(TENANT, USER));
    assertFalse(directory(200, USER, false).enabled(TENANT, USER));
  }

  @Test
  void distinguishesUnavailableStatusFromAnAuthoritativeDenial() {
    assertThrows(
        IdentityUnavailable.class, () -> directory(403, null, false).enabled(TENANT, USER));
    assertThrows(
        IdentityUnavailable.class, () -> directory(503, null, false).enabled(TENANT, USER));
  }

  private static IdentityDirectory directory(int status, UUID subject, boolean enabled) {
    return new IdentityDirectory(
        Map.of(TENANT, USERS),
        (uri, tenant) -> new IdentityDirectory.Status(status, subject, enabled));
  }
}
