package com.arkaa.platform.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableMethodSecurity
public class ResourceServerConfiguration {
  @Bean
  SecurityFilterChain arkaaResourceServer(
      HttpSecurity http, JwtDecoder decoder, ServiceClientAllowList serviceClients) {
    return http.sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
        .oauth2ResourceServer(resource -> resource.jwt(jwt -> jwt.decoder(decoder)))
        .addFilterBefore(new DataScopeFilter(serviceClients), AuthorizationFilter.class)
        .build();
  }

  @Bean
  JwtDecoder arkaaJwtDecoder(
      @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
      @Value("${arkaa.security.audience}") String audience) {
    if (issuer.isBlank() || audience.isBlank()) {
      throw new IllegalArgumentException("The Keycloak issuer and resource audience are required");
    }
    NimbusJwtDecoder decoder = JwtDecoders.fromIssuerLocation(issuer);
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer),
            jwt -> validateAccessToken(jwt, audience)));
    return decoder;
  }

  /** Service clients allowed per operation; none unless configured (CORE-045). */
  @Bean
  ServiceClientAllowList arkaaServiceClients(Environment environment) {
    var configured =
        Binder.get(environment)
            .bind("arkaa.security.service-clients", Bindable.mapOf(String.class, String.class));
    return configured.isBound()
        ? ServiceClientAllowList.parse(configured.get())
        : ServiceClientAllowList.NONE;
  }

  @Bean
  static AnnotationTemplateExpressionDefaults permissionTemplates() {
    return new AnnotationTemplateExpressionDefaults();
  }

  private static OAuth2TokenValidatorResult validateAccessToken(Jwt jwt, String audience) {
    if (jwt.getExpiresAt() == null
        || !"Bearer".equals(jwt.getClaims().get("typ"))
        || jwt.getAudience() == null
        || !jwt.getAudience().contains(audience)) {
      return invalid("Expected an expiring Keycloak access token for this audience");
    }
    if (ServiceTokens.isServiceToken(jwt)) {
      return ServiceTokens.validate(jwt);
    }
    try {
      KeycloakClaims.read(jwt);
    } catch (IllegalArgumentException failure) {
      return invalid("Invalid access token context claims");
    }
    return OAuth2TokenValidatorResult.success();
  }

  private static OAuth2TokenValidatorResult invalid(String reason) {
    return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", reason, null));
  }
}
