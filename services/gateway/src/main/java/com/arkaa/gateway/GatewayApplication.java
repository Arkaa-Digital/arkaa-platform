package com.arkaa.gateway;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

@SpringBootApplication
@EnableConfigurationProperties({
  GatewaySettings.class,
  GatewayApplication.EntitlementSettings.class
})
public class GatewayApplication {
  private static final RedisScript<Long> COUNT =
      RedisScript.of(
          """
          local count = redis.call('INCR', KEYS[1])
          if count == 1 then redis.call('EXPIRE', KEYS[1], 60) end
          return count
          """,
          Long.class);

  public static void main(String[] args) {
    SpringApplication.run(GatewayApplication.class, args);
  }

  @Bean
  SecurityFilterChain gateway(
      HttpSecurity http,
      GatewaySettings settings,
      StringRedisTemplate redis,
      EntitlementSettings entitlements) {
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
        .oauth2ResourceServer(server ->
            server
                .jwt(jwt -> {})
                .authenticationEntryPoint((request, response, error) ->
                    GatewayFilter.problem(
                        request, response, HttpStatus.UNAUTHORIZED, "GATEWAY-TOKEN-INVALID")))
        .addFilterAfter(
            new GatewayFilter(settings, counter(redis)), BearerTokenAuthenticationFilter.class)
        .addFilterAfter(
            new EntitlementGate(entitlements.routes(), entitlementLookup(entitlements)),
            GatewayFilter.class)
        .build();
  }

  private static EntitlementGate.AccessLookup entitlementLookup(EntitlementSettings settings) {
    var factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    var client = RestClient.builder().requestFactory(factory).build();
    return (module, token) -> {
      try {
        var body =
            client
                .get()
                .uri(settings.service().resolve("/api/v1/entitlements/" + module))
                .headers(headers -> headers.setBearerAuth(token))
                .retrieve()
                .body(JsonNode.class);
        return body == null ? null : body.path("access").asString(null);
      } catch (RestClientException failure) {
        return null;
      }
    };
  }

  @ConfigurationProperties("arkaa.gateway.entitlement")
  record EntitlementSettings(URI service, Map<String, String> routes) {
    EntitlementSettings {
      routes = routes == null ? Map.of() : Map.copyOf(routes);
      if (!routes.isEmpty()
          && (service == null
              || !"https".equals(service.getScheme())
              || service.getHost() == null
              || service.getUserInfo() != null
              || service.getQuery() != null
              || service.getFragment() != null)) {
        throw new IllegalArgumentException(
            "An HTTPS entitlement service is required for gated routes");
      }
    }
  }

  static GatewayFilter.Counter counter(StringRedisTemplate redis) {
    return key -> redis.execute(COUNT, List.of(key));
  }
}
