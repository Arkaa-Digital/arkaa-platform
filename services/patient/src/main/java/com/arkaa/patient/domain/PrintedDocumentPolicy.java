package com.arkaa.patient.domain;

import java.util.OptionalInt;

/**
 * PAT-101 AC-PAT1-04: the first card or slip of a patient needs no reason; every reprint needs a
 * reason, is numbered after the last issue and is audited. Free text is kept only for "other".
 */
public final class PrintedDocumentPolicy {
  static final int MIN_REASON_TEXT = 5;
  static final int MAX_REASON_TEXT = 200;

  public enum Reason {
    LOST,
    DAMAGED,
    OTHER
  }

  public enum Refusal {
    REPRINT_REASON_REQUIRED,
    REASON_TEXT_TOO_LONG
  }

  /** The number and reason to record for the next issue; reason is null for the first issue. */
  public record Issue(int reprintNo, Reason reason, String reasonText) {}

  public static final class RefusedException extends RuntimeException {
    private final Refusal refusal;

    public RefusedException(Refusal refusal) {
      super(refusal.name());
      this.refusal = refusal;
    }

    public Refusal refusal() {
      return refusal;
    }
  }

  private PrintedDocumentPolicy() {}

  /**
   * Decides the number and reason of the next issue, or refuses a reprint without a reason.
   *
   * @param lastReprintNo the highest reprint number already issued for this patient and document
   *     type, empty when none was issued yet
   */
  public static Issue next(OptionalInt lastReprintNo, Reason reason, String reasonText) {
    if (lastReprintNo.isEmpty()) {
      return new Issue(0, null, null);
    }
    if (reason == null) {
      throw new RefusedException(Refusal.REPRINT_REASON_REQUIRED);
    }
    String text = null;
    if (reason == Reason.OTHER) {
      text = reasonText == null ? "" : reasonText.strip();
      if (text.length() < MIN_REASON_TEXT) {
        throw new RefusedException(Refusal.REPRINT_REASON_REQUIRED);
      }
      if (text.length() > MAX_REASON_TEXT) {
        throw new RefusedException(Refusal.REASON_TEXT_TOO_LONG);
      }
    }
    return new Issue(lastReprintNo.getAsInt() + 1, reason, text);
  }
}
