package com.arkaa.auth.adapter.in.web;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
class SessionSecurity {
  @Bean
  SecurityFilterChain authSecurity(HttpSecurity http, JwtDecoder decoder) {
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests ->
            requests
                .requestMatchers(HttpMethod.POST, "/api/auth/v1/me/facility")
                .authenticated()
                .requestMatchers(
                    HttpMethod.GET,
                    "/api/v1/me",
                    "/api/auth/v1/me/permissions",
                    "/api/auth/v1/me/roles")
                .authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/identity/settings")
                .authenticated()
                .requestMatchers(HttpMethod.PUT, "/api/v1/identity/settings")
                .authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/identity/providers")
                .authenticated()
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/identity/providers",
                    "/api/v1/identity/providers/*/test",
                    "/api/v1/identity/providers/*/enable",
                    "/api/v1/identity/providers/*/disable")
                .authenticated()
                .requestMatchers(HttpMethod.PUT, "/api/v1/identity/providers/*")
                .authenticated()
                .requestMatchers(HttpMethod.DELETE, "/api/v1/identity/providers/*")
                .authenticated()
                .requestMatchers(
                    HttpMethod.GET, "/api/v1/identity/users", "/api/v1/identity/users/*")
                .authenticated()
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/identity/users",
                    "/api/v1/identity/users/*/password-reset",
                    "/api/v1/identity/users/*/enable",
                    "/api/v1/identity/users/*/disable",
                    "/api/v1/identity/users/*/unlock")
                .authenticated()
                .anyRequest()
                .denyAll())
        .oauth2ResourceServer(resource ->
            resource
                .jwt(jwt -> jwt.decoder(decoder))
                .authenticationEntryPoint((request, response, failure) -> {
                  response.setStatus(401);
                  response.setHeader("WWW-Authenticate", "Bearer");
                  response.setHeader("Cache-Control", "no-store");
                  response.setContentType("application/problem+json");
                  response
                      .getWriter()
                      .write(
                          "{\"status\":401,\"title\":\"Unauthorized\",\"code\":\"SESSION-AUTHENTICATION-REQUIRED\"}");
                }))
        .build();
  }

  @Bean
  JwtDecoder sessionDecoder(
      @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}") String issuer,
      @Value("${arkaa.security.audience:arkaa-platform}") String audience) {
    if (issuer.isBlank() || audience.isBlank()) {
      return token -> {
        throw new BadJwtException("Session token validation is not configured");
      };
    }
    return new SupplierJwtDecoder(() -> {
      NimbusJwtDecoder decoder = JwtDecoders.fromIssuerLocation(issuer);
      decoder.setJwtValidator(
          new DelegatingOAuth2TokenValidator<>(
              JwtValidators.createDefaultWithIssuer(issuer), jwt -> validate(jwt, audience)));
      return decoder;
    });
  }

  static OAuth2TokenValidatorResult validate(Jwt jwt, String audience) {
    var audiences = jwt.getAudience();
    return jwt.getExpiresAt() != null
            && "Bearer".equals(jwt.getClaims().get("typ"))
            && audiences != null
            && audiences.contains(audience)
            && canonicalUuid(jwt.getClaims().get("sub"))
            && canonicalUuid(jwt.getClaims().get("tenant_id"))
        ? OAuth2TokenValidatorResult.success()
        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
  }

  private static boolean canonicalUuid(Object claim) {
    if (!(claim instanceof String value)) return false;
    try {
      return UUID.fromString(value).toString().equalsIgnoreCase(value);
    } catch (IllegalArgumentException failure) {
      return false;
    }
  }
}
