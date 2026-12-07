package com.arkaa.patient.adapter.out.privacy;

import static com.arkaa.patient.adapter.out.privacy.IdentifierProtector.Kind.AADHAAR;
import static com.arkaa.patient.adapter.out.privacy.IdentifierProtector.Kind.PAN;
import static com.arkaa.patient.adapter.out.privacy.IdentifierProtector.Kind.PASSPORT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentifierProtectorTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final String FIXTURE = "FIX00042";

  @Test
  void protect_sameIdentifier_usesRandomEncryptionAndStableTenantIndex() {
    var protector = protector();
    var first = protector.protect(TENANT, PASSPORT, FIXTURE);
    var second = protector.protect(TENANT, PASSPORT, " fix00042 ");
    assertNotEquals(first.ciphertext(), second.ciphertext());
    assertFalse(first.ciphertext().contains(FIXTURE));
    assertEquals(first.blindIndex(), second.blindIndex());
    assertEquals("XXXX 0042", first.masked());
    assertEquals("fixture-key", first.keyVersion());
    assertEquals(FIXTURE, protector.reveal(TENANT, PASSPORT, first));
    assertEquals(first.blindIndex(), protector.blindIndex(TENANT, PASSPORT, FIXTURE));
    assertNotEquals(first.blindIndex(), protector.blindIndex(OTHER_TENANT, PASSPORT, FIXTURE));
  }

  @Test
  void reveal_wrongTenantOrChangedCiphertext_rejectsTheValue() {
    var protector = protector();
    var sealed = protector.protect(TENANT, PASSPORT, FIXTURE);
    assertThrows(
        IllegalArgumentException.class, () -> protector.reveal(OTHER_TENANT, PASSPORT, sealed));
    assertThrows(IllegalArgumentException.class, () -> protector.reveal(TENANT, PAN, sealed));

    byte[] altered = Base64.getUrlDecoder().decode(sealed.ciphertext());
    altered[altered.length - 1] ^= 1;
    var corrupted =
        new IdentifierProtector.ProtectedIdentifier(
            sealed.keyVersion(), Base64.getUrlEncoder().withoutPadding().encodeToString(altered),
            sealed.blindIndex(), sealed.masked());
    assertThrows(
        IllegalArgumentException.class, () -> protector.reveal(TENANT, PASSPORT, corrupted));
  }

  @Test
  void protect_registrationIdentifiers_exposesOnlyTheLastFourCharacters() {
    var protector = protector();
    assertEquals("XXXX XXXX 0042", protector.protect(TENANT, AADHAAR, "0000 0000 0042").masked());
    assertEquals("XXXX 042X", protector.protect(TENANT, PAN, "zzzzz0042x").masked());
    assertThrows(IllegalArgumentException.class, () -> protector.protect(TENANT, AADHAAR, "0000"));
    assertThrows(IllegalArgumentException.class, () -> protector.protect(TENANT, PAN, "fixture"));
    assertThrows(
        IllegalArgumentException.class,
        () -> new IdentifierProtector("fixture-key", new byte[32], new byte[32]));
  }

  private static IdentifierProtector protector() {
    byte[] encryptionKey = new byte[32];
    byte[] indexKey = new byte[32];
    Arrays.fill(encryptionKey, (byte) 0x21);
    Arrays.fill(indexKey, (byte) 0x42);
    return new IdentifierProtector("fixture-key", encryptionKey, indexKey);
  }
}
