package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.application.Directory.Candidate;
import com.arkaa.patient.application.Directory.Duplicate;
import com.arkaa.patient.application.Directory.Filter;
import com.arkaa.patient.application.Directory.Row;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DirectoryTest {
  @Test
  void pageKeepsAnImmutableSnapshot() {
    var rows = new java.util.ArrayList<Row>();
    var page = new Directory.Page(rows, null);
    rows.add(
        new Row(
            UUID.randomUUID(),
            "OPD00000001",
            "98XXXXXX10",
            "Fixture",
            null,
            "OTHER",
            null,
            "ACTIVE",
            java.time.Instant.EPOCH,
            false));
    assertTrue(page.items().isEmpty());
    assertThrows(UnsupportedOperationException.class, () -> page.items().add(rows.getFirst()));
  }

  @Test
  void matchingMobileNameAndBirthScoresOnlyVisibleCandidates() {
    var row =
        new Row(
            UUID.randomUUID(),
            "OPD00000001",
            "98XXXXXX10",
            "Fixture",
            null,
            "OTHER",
            null,
            "ACTIVE",
            java.time.Instant.EPOCH,
            false);
    var match = new Candidate(row, true, true, true);
    assertEquals(85, match.scored().score());
    assertEquals(30, new Candidate(row, true, false, false).scored().score());
    assertFalse(row.csv().contains(row.id().toString()));
  }

  @Test
  void rejectsUnboundedRequestsAndIncompleteDuplicates() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new Filter("ALL", null, null, null, null, null, null, null, 101, null));
    assertThrows(IllegalArgumentException.class, () -> new Duplicate("", "", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new Filter("SQL", null, null, null, null, null, null, null, 10, null));
  }

  @Test
  void preventsSpreadsheetFormulaExecution() {
    var row =
        new Row(
            UUID.randomUUID(),
            "OPD00000001",
            "98XXXXXX10",
            " =1+1",
            null,
            "OTHER",
            null,
            "ACTIVE",
            java.time.Instant.EPOCH,
            true);
    assertTrue(row.csv().startsWith("\"' =1+1\""));
  }
}
