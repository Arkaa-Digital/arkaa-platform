package com.arkaa.auth.adapter.out.persistence;

import com.arkaa.auth.application.IdentityProviders;
import com.arkaa.auth.domain.ClientSecret;
import com.arkaa.kernel.domain.UuidV7;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps provider client secrets encrypted with AES-GCM, bound to their tenant and provider, in a
 * table no API read path selects. It offers no read operation.
 */
public final class EncryptedProviderSecrets implements IdentityProviders.SecretVault {
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BITS = 128;

  private final JdbcTemplate jdbc;
  private final TransactionTemplate write;
  private final SecureRandom random = new SecureRandom();
  private final UuidV7 ids = new UuidV7();
  private final SecretKeySpec key;
  private final String keyReference;

  public EncryptedProviderSecrets(DataSource source, byte[] key, String keyReference) {
    if (key == null || key.length != 32) {
      throw new IllegalArgumentException("A 256-bit provider secret key is required");
    }
    if (keyReference == null || keyReference.isBlank() || keyReference.length() > 120) {
      throw new IllegalArgumentException("A provider secret key reference is required");
    }
    this.key = new SecretKeySpec(key, "AES");
    this.keyReference = keyReference;
    jdbc = new JdbcTemplate(source);
    write = new TransactionTemplate(new JdbcTransactionManager(source));
  }

  @Override
  public void keep(UUID tenant, UUID actor, UUID provider, ClientSecret secret) {
    var ciphertext = encrypt(tenant, provider, Objects.requireNonNull(secret));
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      jdbc.update(
          """
          INSERT INTO auth_service.identity_provider_secret (
            id, tenant_id, created_by, updated_by, provider_id, secret_ciphertext, key_reference)
          VALUES (?, ?, ?, ?, ?, ?, ?)
          ON CONFLICT (tenant_id, provider_id) DO UPDATE SET
            updated_by = EXCLUDED.updated_by,
            secret_ciphertext = EXCLUDED.secret_ciphertext,
            key_reference = EXCLUDED.key_reference
          """,
          ids.generate(),
          tenant,
          actor,
          actor,
          provider,
          ciphertext,
          keyReference);
    });
  }

  @Override
  public void discard(UUID tenant, UUID provider) {
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      jdbc.update(
          "DELETE FROM auth_service.identity_provider_secret"
              + " WHERE tenant_id = ? AND provider_id = ?",
          tenant,
          provider);
    });
  }

  byte[] encrypt(UUID tenant, UUID provider, ClientSecret secret) {
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    try {
      byte[] encrypted =
          cipher(Cipher.ENCRYPT_MODE, nonce, tenant, provider)
              .doFinal(secret.reveal().getBytes(StandardCharsets.UTF_8));
      return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
    } catch (GeneralSecurityException failure) {
      throw new IllegalStateException("The client secret could not be protected", failure);
    }
  }

  String decrypt(UUID tenant, UUID provider, byte[] value) {
    var buffer = ByteBuffer.wrap(Objects.requireNonNull(value));
    byte[] nonce = new byte[NONCE_BYTES];
    try {
      buffer.get(nonce);
      byte[] encrypted = new byte[buffer.remaining()];
      buffer.get(encrypted);
      return new String(
          cipher(Cipher.DECRYPT_MODE, nonce, tenant, provider).doFinal(encrypted),
          StandardCharsets.UTF_8);
    } catch (GeneralSecurityException | RuntimeException failure) {
      throw new IllegalStateException("The client secret could not be read");
    }
  }

  private Cipher cipher(int mode, byte[] nonce, UUID tenant, UUID provider)
      throws GeneralSecurityException {
    var cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
    cipher.updateAAD(
        (Objects.requireNonNull(tenant) + ":" + Objects.requireNonNull(provider))
            .getBytes(StandardCharsets.US_ASCII));
    return cipher;
  }

  private void tenantScope(UUID tenant) {
    jdbc.queryForObject(
        "SELECT pg_catalog.set_config('app.tenant_id', ?, true)",
        String.class,
        Objects.requireNonNull(tenant).toString());
  }
}
