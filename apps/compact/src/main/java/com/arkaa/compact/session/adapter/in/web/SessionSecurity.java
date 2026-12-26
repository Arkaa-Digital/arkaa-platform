package com.arkaa.compact.session.adapter.in.web;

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
  SecurityFilterChain compactSecurity(
      HttpSecurity http, JwtDecoder decoder, @Value("${arkaa.compact.manifest:}") String manifest) {
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests -> {
          requests.requestMatchers(HttpMethod.GET, "/api/v1/me").authenticated();
          if (!manifest.isBlank()) {
            requests
                .requestMatchers(
                    "/api/auth/**",
                    "/api/organisation/**",
                    "/api/configuration/**",
                    "/api/workflow/**",
                    "/api/v1/audit/**",
                    "/api/v1/identity/**",
                    "/api/v1/patients",
                    "/api/v1/patients/**")
                .authenticated();
          }
          requests.anyRequest().denyAll();
        })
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
