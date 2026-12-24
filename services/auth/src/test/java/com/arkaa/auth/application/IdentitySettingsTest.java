package com.arkaa.auth.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.application.IdentitySettings.Settings;
import com.arkaa.auth.domain.PasswordPolicy;
import com.arkaa.auth.domain.SignInOptions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentitySettingsTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  private final MemoryStore store = new MemoryStore();
  private final List<String> audit = store.audit;
  private final IdentitySettings settings = new IdentitySettings(store);

  @Test
  void read_returnsSafeDefaultsWhenNothingIsStored() {
    var current = settings.read(TENANT);
    assertEquals(Settings.defaults(), current);
    assertEquals(SignInOptions.Settings.defaults(), current.signIn());
    assertEquals(30, current.sessionIdleTimeoutMinutes());
  }

  @Test
  void update_storesForTheTenantOnlyAndAuditsBeforeAndAfter() {
    var change = new Settings(new SignInOptions.Settings(true, true), stricterPolicy(), 15);
    settings.update(TENANT, ACTOR, change);

    assertEquals(change, settings.read(TENANT));
    assertEquals(Settings.defaults(), settings.read(OTHER_TENANT));
    assertEquals(1, audit.size());
    assertTrue(audit.getFirst().startsWith(TENANT + "|" + ACTOR + "|" + Settings.defaults()));
  }

  @Test
  void update_refusesAWeakerPasswordPolicyWithoutStoringOrAuditing() {
    var weaker = new PasswordPolicy(12, false, true, true, false, 0, 0, 5);
    var change = new Settings(SignInOptions.Settings.defaults(), weaker, 30);

    assertThrows(PasswordPolicy.WeakerPolicy.class, () -> settings.update(TENANT, ACTOR, change));
    assertEquals(Settings.defaults(), settings.read(TENANT));
    assertTrue(audit.isEmpty());
  }

  @Test
  void update_refusesDisablingLocalLoginWithoutAWorkingProvider() {
    var change =
        new Settings(new SignInOptions.Settings(true, false), PasswordPolicy.defaults(), 30);

    assertThrows(IllegalArgumentException.class, () -> settings.update(TENANT, ACTOR, change));
    assertTrue(audit.isEmpty());
  }

  @Test
  void update_allowsDisablingLocalLoginWithAnEnabledTestedProviderOfTheSameTenant() {
    store.providers.put(TENANT, List.of(new SignInOptions.Provider("Staff account", true, true)));
    var change =
        new Settings(new SignInOptions.Settings(true, false), PasswordPolicy.defaults(), 30);

    settings.update(TENANT, ACTOR, change);
    assertEquals(change, settings.read(TENANT));
    assertThrows(
        IllegalArgumentException.class, () -> settings.update(OTHER_TENANT, ACTOR, change));
  }

  @Test
  void settings_refuseAnIdleTimeoutOutsideTheContractRange() {
    var signIn = SignInOptions.Settings.defaults();
    var policy = PasswordPolicy.defaults();
    assertThrows(IllegalArgumentException.class, () -> new Settings(signIn, policy, 4));
    assertThrows(IllegalArgumentException.class, () -> new Settings(signIn, policy, 481));
    assertThrows(IllegalArgumentException.class, () -> new Settings(null, policy, 30));
  }

  private static PasswordPolicy stricterPolicy() {
    return new PasswordPolicy(14, true, true, true, true, 5, 90, 4);
  }

  private static final class MemoryStore implements IdentitySettings.Store {
    private final Map<UUID, Settings> settings = new HashMap<>();
    private final Map<UUID, List<SignInOptions.Provider>> providers = new HashMap<>();
    private final List<String> audit = new ArrayList<>();

    @Override
    public Optional<Settings> find(UUID tenant) {
      return Optional.ofNullable(settings.get(tenant));
    }

    @Override
    public List<SignInOptions.Provider> providers(UUID tenant) {
      return providers.getOrDefault(tenant, List.of());
    }

    @Override
    public void save(UUID tenant, UUID actor, Settings value) {
      var before = settings.getOrDefault(tenant, Settings.defaults());
      settings.put(tenant, value);
      audit.add(tenant + "|" + actor + "|" + before + "|" + value);
    }
  }
}
