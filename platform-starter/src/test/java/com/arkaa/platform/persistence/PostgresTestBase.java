package com.arkaa.platform.persistence;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
public abstract class PostgresTestBase {
  @Container
  protected static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer("postgres:17-alpine");
}
