package com.arkaa.platform.security;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Operations each calling service may perform here with a service credential (standard 02 §10,
 * CORE-045). Configured as {@code arkaa.security.service-clients.<client-id>=OP.A.B,OP.C.D}; an
 * unlisted client may perform nothing. Platform ({@code SA.}) operations are never allowed.
 */
public record ServiceClientAllowList(Map<String, Set<String>> operationsByClient) {
  public static final ServiceClientAllowList NONE = new ServiceClientAllowList(Map.of());

  public ServiceClientAllowList {
    operationsByClient = Map.copyOf(operationsByClient);
    operationsByClient.forEach(
        (client, operations) -> {
          if (!ServiceTokens.CLIENT.matcher(client).matches()) {
            throw new IllegalArgumentException("Invalid service client id");
          }
          for (var operation : operations) {
            if (!KeycloakClaims.PERMISSION.matcher(operation).matches()
                || operation.startsWith("SA.")) {
              throw new IllegalArgumentException("Invalid service operation");
            }
          }
        });
  }

  static ServiceClientAllowList parse(Map<String, String> configured) {
    var parsed = new HashMap<String, Set<String>>();
    configured.forEach(
        (client, operations) ->
            parsed.put(
                client,
                Arrays.stream(operations.split(","))
                    .map(String::strip)
                    .filter(operation -> !operation.isEmpty())
                    .collect(Collectors.toUnmodifiableSet())));
    return new ServiceClientAllowList(parsed);
  }

  public Set<String> operations(String client) {
    return operationsByClient.getOrDefault(client, Set.of());
  }
}
