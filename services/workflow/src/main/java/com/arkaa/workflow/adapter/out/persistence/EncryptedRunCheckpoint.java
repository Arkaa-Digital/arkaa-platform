package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

public final class EncryptedRunCheckpoint {
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BITS = 128;
  private static final int MAX_BYTES = 1_048_576;
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_LONG_FOR_INTS).build();
  private static final TypeReference<List<Map<String, Object>>> ROWS = new TypeReference<>() {};

  private final SecureRandom random = new SecureRandom();
  private final SecretKeySpec key;

  public EncryptedRunCheckpoint(byte[] key) {
    if (key == null || key.length != 32) {
      throw new IllegalArgumentException("A 256-bit checkpoint key is required");
    }
    this.key = new SecretKeySpec(key, "AES");
  }

  public byte[] encode(Scope scope, UUID runId, int nextStep, List<Map<String, Object>> rows) {
    byte[] plaintext = JSON.writeValueAsBytes(rows);
    if (plaintext.length > MAX_BYTES) {
      throw new IllegalArgumentException("Pipeline checkpoint exceeds the size limit");
    }
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    try {
      byte[] encrypted =
          cipher(Cipher.ENCRYPT_MODE, nonce, scope, runId, nextStep).doFinal(plaintext);
      return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
    } catch (GeneralSecurityException failure) {
      throw new IllegalStateException("Pipeline checkpoint could not be protected", failure);
    }
  }

  public List<Map<String, Object>> decode(Scope scope, UUID runId, int nextStep, byte[] value) {
    if (value == null) {
      return List.of();
    }
    var buffer = ByteBuffer.wrap(value);
    byte[] nonce = new byte[NONCE_BYTES];
    try {
      buffer.get(nonce);
      byte[] cipherText = new byte[buffer.remaining()];
      buffer.get(cipherText);
      byte[] plaintext =
          cipher(Cipher.DECRYPT_MODE, nonce, scope, runId, nextStep).doFinal(cipherText);
      return JSON.readValue(plaintext, ROWS);
    } catch (GeneralSecurityException | RuntimeException failure) {
      throw new IllegalStateException("Pipeline checkpoint could not be read");
    }
  }

  private Cipher cipher(int mode, byte[] nonce, Scope scope, UUID runId, int step)
      throws GeneralSecurityException {
    var cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
    String binding =
        scope.tenantId()
            + ":"
            + scope.facilityId()
            + ":"
            + scope.actorId()
            + ":"
            + runId
            + ":"
            + step;
    cipher.updateAAD(binding.getBytes(StandardCharsets.US_ASCII));
    return cipher;
  }
}
