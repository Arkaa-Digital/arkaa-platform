package com.arkaa.workflow.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EncryptedRunCheckpointTest {
  private static final Scope SCOPE =
      new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private static final UUID RUN = UUID.randomUUID();
  private static final List<Map<String, Object>> ROWS =
      List.of(Map.of("value", "synthetic sample"));

  @Test
  void decode_bindsEncryptedRowsToTheRunScopeAndStep() {
    var codec = new EncryptedRunCheckpoint(new byte[32]);
    byte[] encrypted = codec.encode(SCOPE, RUN, 1, ROWS);
    assertFalse(new String(encrypted, StandardCharsets.ISO_8859_1).contains("synthetic sample"));
    assertFalse(Arrays.equals(encrypted, codec.encode(SCOPE, RUN, 1, ROWS)));
    assertEquals(ROWS, codec.decode(SCOPE, RUN, 1, encrypted));
    var other = new Scope(UUID.randomUUID(), SCOPE.facilityId(), SCOPE.actorId());
    assertThrows(IllegalStateException.class, () -> codec.decode(other, RUN, 1, encrypted));
    assertThrows(IllegalStateException.class, () -> codec.decode(SCOPE, RUN, 2, encrypted));
    encrypted[encrypted.length - 1] ^= 1;
    assertThrows(IllegalStateException.class, () -> codec.decode(SCOPE, RUN, 1, encrypted));
  }

  @Test
  void encode_rejectsOversizedCheckpointsAndInvalidKeys() {
    var codec = new EncryptedRunCheckpoint(new byte[32]);
    assertThrows(
        IllegalArgumentException.class,
        () -> codec.encode(SCOPE, RUN, 1, List.of(Map.of("value", "x".repeat(1_048_577)))));
    assertThrows(IllegalArgumentException.class, () -> new EncryptedRunCheckpoint(new byte[4]));
  }
}
