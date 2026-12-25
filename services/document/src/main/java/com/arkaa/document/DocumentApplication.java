package com.arkaa.document;

import com.arkaa.document.adapter.DocumentConfiguration;
import com.arkaa.document.adapter.storage.DocumentStorageConfiguration;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * CORE-046: the document service as its own application, for the compact and distributed
 * runtimes. Generation is open only to the service clients allow-listed per operation.
 */
@SpringBootApplication
@Import({
  PersistenceConfiguration.class,
  ResourceServerConfiguration.class,
  DocumentConfiguration.class,
  DocumentStorageConfiguration.class
})
public class DocumentApplication {
  public static void main(String[] args) {
    SpringApplication.run(DocumentApplication.class, args);
  }
}
