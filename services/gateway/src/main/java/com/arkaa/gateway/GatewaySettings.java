package com.arkaa.gateway;

import java.net.InetAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("arkaa.gateway")
record GatewaySettings(
    Map<String, UUID> tenantHosts,
    Set<String> tokenHosts,
    Set<String> trustedIngress,
    int tenantRequestsPerMinute,
    int publicRequestsPerMinute) {
  GatewaySettings {
    tenantHosts = tenantHosts == null ? Map.of() : Map.copyOf(tenantHosts);
    tokenHosts = tokenHosts == null ? Set.of() : Set.copyOf(tokenHosts);
    trustedIngress =
        trustedIngress == null
            ? Set.of()
            : trustedIngress.stream()
                .map(InetAddress::ofLiteral)
                .map(InetAddress::getHostAddress)
                .collect(Collectors.toUnmodifiableSet());
    if (tenantRequestsPerMinute < 1 || publicRequestsPerMinute < 1) {
      throw new IllegalArgumentException("Both gateway request limits must be positive");
    }
  }
}
