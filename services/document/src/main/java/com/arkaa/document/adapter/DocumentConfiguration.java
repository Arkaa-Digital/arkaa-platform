package com.arkaa.document.adapter;

import static com.arkaa.document.application.DocumentService.VERIFY_PATH;

import com.arkaa.document.adapter.DocumentStore.Verification;
import com.arkaa.document.application.DocumentGeneration;
import com.arkaa.document.application.DocumentService;
import com.arkaa.document.application.DocumentService.PdfStorage;
import java.net.URI;
import java.time.Clock;
import java.time.OffsetDateTime;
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
@Import({DocumentConfiguration.VerificationEndpoint.class, GenerationEndpoint.class})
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
  DocumentGeneration documentGeneration(DocumentService documents) {
    return new DocumentGeneration(documents);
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

  /**
   * Public, unauthenticated answer: genuine or not, the document type, the hospital and the issue
   * date only. The document number is never shown, as it may identify a patient (PAT-101 Q4).
   */
  public record PublicVerification(
      String status, String documentType, String hospital, OffsetDateTime issuedAt) {}

  @RestController
  public record VerificationEndpoint(DocumentStore store) {
    @GetMapping(VERIFY_PATH + "{code}")
    public ResponseEntity<PublicVerification> verify(@PathVariable("code") String code) {
      Verification found = store.verify(code);
      return ResponseEntity.ofNullable(
          found == null
              ? null
              : new PublicVerification(
                  found.status(), found.documentType(), found.hospital(), found.issuedAt()));
    }
  }
}
