package com.arkaa.patient.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Refusal;
import com.arkaa.patient.domain.PrintedDocumentPolicy.RefusedException;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class PrintedDocumentPolicyTest {
  @Test
  void theFirstCardNeedsNoReasonAndIsNotAReprint() {
    var issue = PrintedDocumentPolicy.next(OptionalInt.empty(), null, null);
    assertEquals(0, issue.reprintNo());
    assertEquals(null, issue.reason());
  }

  @Test
  void aReprintWithoutAReasonIsRefused() {
    var refused =
        assertThrows(
            RefusedException.class,
            () -> PrintedDocumentPolicy.next(OptionalInt.of(0), null, null));
    assertEquals(Refusal.REPRINT_REASON_REQUIRED, refused.refusal());
  }

  @Test
  void aReprintForALostCardIsNumberedAfterTheLastIssue() {
    assertEquals(1, PrintedDocumentPolicy.next(OptionalInt.of(0), Reason.LOST, null).reprintNo());
    assertEquals(
        3, PrintedDocumentPolicy.next(OptionalInt.of(2), Reason.DAMAGED, " ").reprintNo());
  }

  @Test
  void anOtherReasonNeedsAShortText() {
    var blank =
        assertThrows(
            RefusedException.class,
            () -> PrintedDocumentPolicy.next(OptionalInt.of(0), Reason.OTHER, "  "));
    assertEquals(Refusal.REPRINT_REASON_REQUIRED, blank.refusal());
    var tooLong =
        assertThrows(
            RefusedException.class,
            () -> PrintedDocumentPolicy.next(OptionalInt.of(0), Reason.OTHER, "x".repeat(201)));
    assertEquals(Refusal.REASON_TEXT_TOO_LONG, tooLong.refusal());
    var issue = PrintedDocumentPolicy.next(OptionalInt.of(0), Reason.OTHER, "  Name corrected  ");
    assertEquals("Name corrected", issue.reasonText());
  }

  @Test
  void aReasonOnTheFirstIssueIsIgnored() {
    var issue = PrintedDocumentPolicy.next(OptionalInt.empty(), Reason.LOST, "lost");
    assertEquals(null, issue.reason());
    assertEquals(null, issue.reasonText());
  }

  @Test
  void reasonTextIsKeptOnlyForOther() {
    var issue = PrintedDocumentPolicy.next(OptionalInt.of(0), Reason.LOST, "on the bus");
    assertEquals(null, issue.reasonText());
  }
}
