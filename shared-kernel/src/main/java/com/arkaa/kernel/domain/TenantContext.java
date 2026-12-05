package com.arkaa.kernel.domain;

import java.util.Objects;
import java.util.UUID;

public record TenantContext(UUID tenantId) {
  public TenantContext {
    Objects.requireNonNull(tenantId, "tenantId");
  }
}
