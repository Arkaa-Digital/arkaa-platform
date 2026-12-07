package com.arkaa.patient.adapter.out.privacy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Protects canonical registration identifiers before they cross the persistence boundary. */
public final class IdentifierProtector {
  private static final int KEY_BYTES = 32;
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BITS = 128;
  private static final Pattern AADHAAR_FORMAT = Pattern.compile("[0-9]{12}");
  private static final Pattern PAN_FORMAT = Pattern.compile("[A-Z]{5}[0-9]{4}[A-Z]");
  private static final Pattern KEY_VERSION_FORMAT = Pattern.compile("[A-Za-z0-9_-]{1,40}");
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

  public enum Kind {
    AADHAAR,
    PAN,
    PASSPORT
  }

  public record ProtectedIdentifier(
      String keyVersion, String ciphertext, String blindIndex, String masked) {
    @Override
    public String toString() {
      return "ProtectedIdentifier[redacted]";
    }
  }

  private final String keyVersion;
  private final SecretKeySpec encryptionKey;
  private final SecretKeySpec searchKey;
  private final SecureRandom random = new SecureRandom();

  public IdentifierProtector(String keyVersion, byte[] encryptionKey, byte[] searchKey) {
    if (keyVersion == null
        || !KEY_VERSION_FORMAT.matcher(keyVersion).matches()
        || encryptionKey == null
        || encryptionKey.length != KEY_BYTES
        || searchKey == null
        || searchKey.length != KEY_BYTES
        || MessageDigest.isEqual(encryptionKey, searchKey)) {
      throw new IllegalArgumentException(
          "Identifier protection requires a version and two distinct keys");
    }
    this.keyVersion = keyVersion;
    this.encryptionKey = new SecretKeySpec(encryptionKey, "AES");
    this.searchKey = new SecretKeySpec(searchKey, "HmacSHA256");
  }

  public ProtectedIdentifier protect(UUID tenant, Kind kind, String value) {
    String canonical = canonical(kind, value);
    byte[] context = context(tenant, kind);
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    try {
      byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, nonce, context).doFinal(bytes(canonical));
      return new ProtectedIdentifier(
          keyVersion,
          ENCODER.encodeToString(
              ByteBuffer.allocate(nonce.length + encrypted.length)
                  .put(nonce)
                  .put(encrypted)
                  .array()),
          index(context, canonical),
          mask(kind, canonical));
    } catch (GeneralSecurityException failure) {
      throw new IllegalStateException("Identifier protection failed", failure);
    }
  }

  public String blindIndex(UUID tenant, Kind kind, String value) {
    return index(context(tenant, kind), canonical(kind, value));
  }

  /** The caller must authorise and audit any use of the clear value. */
  public String reveal(UUID tenant, Kind kind, ProtectedIdentifier value) {
    byte[] scope = context(tenant, kind);
    if (value == null || !keyVersion.equals(value.keyVersion()) || value.ciphertext() == null) {
      throw new IllegalArgumentException("Identifier cannot be read");
    }
    try {
      var packed = ByteBuffer.wrap(DECODER.decode(value.ciphertext()));
      if (packed.remaining() <= NONCE_BYTES + TAG_BITS / Byte.SIZE) {
        throw new IllegalArgumentException("Identifier cannot be read");
      }
      byte[] nonce = new byte[NONCE_BYTES];
      packed.get(nonce);
      byte[] ciphertext = new byte[packed.remaining()];
      packed.get(ciphertext);
      return new String(
          cipher(Cipher.DECRYPT_MODE, nonce, scope).doFinal(ciphertext), StandardCharsets.UTF_8);
    } catch (GeneralSecurityException | IllegalArgumentException failure) {
      throw new IllegalArgumentException("Identifier cannot be read");
    }
  }

  private Cipher cipher(int mode, byte[] nonce, byte[] context) throws GeneralSecurityException {
    var cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, encryptionKey, new GCMParameterSpec(TAG_BITS, nonce));
    cipher.updateAAD(context);
    return cipher;
  }

  private String index(byte[] context, String value) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(searchKey);
      mac.update(context);
      mac.update((byte) 0);
      return ENCODER.encodeToString(mac.doFinal(bytes(value)));
    } catch (GeneralSecurityException failure) {
      throw new IllegalStateException("Identifier lookup is unavailable", failure);
    }
  }

  private byte[] context(UUID tenant, Kind kind) {
    return bytes(
        "patient-identifier:"
            + keyVersion
            + ":"
            + Objects.requireNonNull(tenant, "tenant")
            + ":"
            + Objects.requireNonNull(kind, "kind").name());
  }

  private static String canonical(Kind kind, String value) {
    Objects.requireNonNull(kind, "kind");
    if (value == null
        || value.isBlank()
        || value.length() > 128
        || value.codePoints().anyMatch(Character::isISOControl)) {
      throw new IllegalArgumentException("Invalid registration identifier");
    }
    String canonical = value.strip().toUpperCase(Locale.ROOT);
    if (kind == Kind.AADHAAR) {
      canonical = canonical.replace(" ", "");
      if (!AADHAAR_FORMAT.matcher(canonical).matches()) {
        throw new IllegalArgumentException("Invalid registration identifier");
      }
    } else if (kind == Kind.PAN && !PAN_FORMAT.matcher(canonical).matches()) {
      throw new IllegalArgumentException("Invalid registration identifier");
    }
    return canonical;
  }

  private static String mask(Kind kind, String value) {
    int length = value.codePointCount(0, value.length());
    if (length <= 4) {
      return "XXXX";
    }
    String tail = value.substring(value.offsetByCodePoints(value.length(), -4));
    return (kind == Kind.AADHAAR ? "XXXX XXXX " : "XXXX ") + tail;
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }
}
