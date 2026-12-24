package com.arkaa.encounter.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.encounter.domain.CareEpisodeInput.EpisodeType;
import com.arkaa.encounter.domain.EncounterInput.PayerClass;
import com.arkaa.encounter.domain.EncounterInput.Type;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EncounterStatusTest {
  @Test
  void openEncounters_finishOnceAsCompletedOrCancelled() {
    assertTrue(EncounterStatus.IN_PROGRESS.canFinishAs(EncounterStatus.COMPLETED));
    assertTrue(EncounterStatus.ARRIVED.canFinishAs(EncounterStatus.CANCELLED));
    assertFalse(EncounterStatus.IN_PROGRESS.canFinishAs(EncounterStatus.ARRIVED));
    assertFalse(EncounterStatus.COMPLETED.canFinishAs(EncounterStatus.CANCELLED));
    assertFalse(EncounterStatus.CANCELLED.canFinishAs(EncounterStatus.COMPLETED));
    assertEquals(
        2, Arrays.stream(EncounterStatus.values()).filter(EncounterStatus::finished).count());
  }

  @Test
  void inputs_requireTheirKeys() {
    var id = UUID.randomUUID();
    assertThrows(
        IllegalArgumentException.class,
        () -> new EncounterInput(null, Type.OP, id, null, PayerClass.CASH, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new EncounterInput(id, Type.OP, null, null, PayerClass.CASH, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new EncounterInput(id, null, id, null, PayerClass.CASH, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new EncounterInput(id, Type.OP, id, null, null, null, null));
    assertThrows(
        IllegalArgumentException.class, () -> new CareEpisodeInput(null, EpisodeType.OTHER));
    assertThrows(IllegalArgumentException.class, () -> new CareEpisodeInput(id, null));
    assertEquals(id, new CareEpisodeInput(id, EpisodeType.DIALYSIS).patientId());
  }
}
