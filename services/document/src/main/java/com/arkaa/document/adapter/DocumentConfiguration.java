package com.arkaa.document.adapter;

import static com.arkaa.document.application.DocumentService.VERIFY_PATH;

import com.arkaa.document.adapter.DocumentStore.Verification;
import com.arkaa.document.application.DocumentService;
import com.arkaa.document.application.DocumentService.PdfStorage;
import java.net.URI;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@Configuration(proxyBeanMethods = false)
@Import(DocumentConfiguration.VerificationEndpoint.class)
public class DocumentConfiguration {
  @Bean
  DocumentService documentService(
      DocumentStore store,
      PdfStorage storage,
      PlatformTransactionManager manager,
      @Value("${arkaa.document.verification-origin}") URI origin) {
    if (!"https".equals(origin.getScheme())
        || origin.getHost() == null
        || origin.getUserInfo() != null) {
      throw new IllegalArgumentException("An HTTPS verification origin is required");
    }
    return new DocumentService(
        store,
        new PdfRenderer(),
        storage,
        origin,
        Clock.systemUTC(),
        new TransactionTemplate(manager));
  }

  @Bean
  DocumentStore documentStore(JdbcClient sql) {
    return new DocumentStore(sql);
  }

  @Bean
  @Order(0)
  SecurityFilterChain documentVerification(HttpSecurity http) {
    return http.securityMatcher(
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET, VERIFY_PATH + "{code}"))
        .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
        .build();
  }

  @RestController
  public record VerificationEndpoint(DocumentStore store) {
    @GetMapping(VERIFY_PATH + "{code}")
    public ResponseEntity<Verification> verify(@PathVariable("code") String code) {
      return ResponseEntity.ofNullable(store.verify(code));
    }
  }
}
