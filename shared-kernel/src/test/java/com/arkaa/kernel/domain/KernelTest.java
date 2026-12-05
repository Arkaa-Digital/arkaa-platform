package com.arkaa.kernel.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KernelTest {
  private static final UUID ID = UUID.fromString("01900000-0000-7000-8000-000000000001");

  @Test
  void contextsAndReferencesCarryIdentifiers() {
    assertEquals(ID, new TenantContext(ID).tenantId());
    assertEquals(ID, new FacilityContext(ID).facilityId());
    assertEquals(ID, new PatientRef(ID).id());
    assertEquals(ID, new EncounterRef(ID).id());
    assertEquals(ID, new PractitionerRef(ID).id());
    assertThrows(NullPointerException.class, () -> new TenantContext(null));
    assertThrows(NullPointerException.class, () -> new FacilityContext(null));
    assertThrows(NullPointerException.class, () -> new PatientRef(null));
    assertThrows(NullPointerException.class, () -> new EncounterRef(null));
    assertThrows(NullPointerException.class, () -> new PractitionerRef(null));
  }

  @Test
  void uuidUsesVersionSevenAndEncodesUnixMilliseconds() {
    var now = Instant.parse("2026-12-05T08:00:00Z");
    var generator = new UuidV7(Clock.fixed(now, ZoneOffset.UTC));
    UUID first = generator.generate();
    assertEquals(7, first.version());
    assertEquals(2, first.variant());
    assertEquals(now.toEpochMilli(), first.getMostSignificantBits() >>> 16);
    assertNotEquals(first, generator.generate());
    assertEquals(7, new UuidV7().generate().version());
    var invalid = new UuidV7(Clock.fixed(Instant.ofEpochMilli(-1), ZoneOffset.UTC));
    assertThrows(IllegalStateException.class, invalid::generate);
  }

  @Test
  void moneyFitsNumericFourteenTwoWithoutRounding() {
    var inr = Currency.getInstance("INR");
    var money = new Money(new BigDecimal("999999999999.9"), inr);
    assertEquals(new BigDecimal("999999999999.90"), money.amount());
    assertEquals(inr, money.currency());
    assertThrows(
        IllegalArgumentException.class, () -> new Money(new BigDecimal("1000000000000"), inr));
    assertThrows(ArithmeticException.class, () -> new Money(new BigDecimal("1.001"), inr));
  }

  @Test
  void quantityKeepsExactValueAndUnit() {
    var value = new BigDecimal("1.2345");
    var quantity = new Quantity(value, "mg");
    assertEquals(value, quantity.value());
    assertEquals("mg", quantity.unit());
    assertThrows(IllegalArgumentException.class, () -> new Quantity(value, " "));
  }

  @Test
  void problemDetailsCarryStableCodeAndStandardFields() {
    var type = URI.create("https://example.test/problems/invalid-input");
    var instance = URI.create("/requests/123");
    var problem =
        new ProblemDetails(
            type, "Invalid input", 400, "A field is invalid", instance, "CORE-INPUT-INVALID");
    assertEquals(type, problem.type());
    assertEquals("Invalid input", problem.title());
    assertEquals(400, problem.status());
    assertEquals("A field is invalid", problem.detail());
    assertEquals(instance, problem.instance());
    assertEquals("CORE-INPUT-INVALID", problem.code());
    assertThrows(
        IllegalArgumentException.class,
        () -> new ProblemDetails(type, "Invalid input", 400, null, null, "invalid"));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ProblemDetails(type, "Invalid input", 700, null, null, "CORE-INPUT-INVALID"));
  }
}
