package com.arkaa.compact.session.adapter.out.preview;

import com.arkaa.compact.session.application.SessionLookup;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class PreviewSessionLookup implements SessionLookup {
  private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final NamedId FACILITY =
      new NamedId(UUID.fromString("0190a000-0000-7000-8000-000000000001"), "Demo Hospital");
  private final UUID enabled;
  private final UUID disabled;

  PreviewSessionLookup(
      @Value("${arkaa.session.preview-user:}") String enabled,
      @Value("${arkaa.session.preview-disabled-user:}") String disabled) {
    this.enabled = enabled.isBlank() ? null : UUID.fromString(enabled);
    this.disabled = disabled.isBlank() ? null : UUID.fromString(disabled);
  }

  @Override
  public Optional<Session> find(UUID tenant, UUID user) {
    if (!TENANT.equals(tenant) || user.equals(disabled) || !user.equals(enabled)) {
      return Optional.empty();
    }
    return Optional.of(
        new Session(
            new User(user, "Demo Administrator"),
            new NamedId(tenant, "Demo Tenant"),
            List.of(FACILITY),
            List.of("TEN.ORG.VIEW", "IAM.USER.VIEW", "CFG.SETTING.VIEW", "MDM.MASTER.VIEW"),
            List.of("TEN", "IAM", "CFG", "MDM")));
  }
}
