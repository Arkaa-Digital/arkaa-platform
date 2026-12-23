package com.arkaa.encounter.domain;

/** PLANNED > ARRIVED > IN_PROGRESS > COMPLETED | CANCELLED; finished encounters are final. */
public enum EncounterStatus {
  PLANNED,
  ARRIVED,
  IN_PROGRESS,
  COMPLETED,
  CANCELLED;

  public boolean finished() {
    return this == COMPLETED || this == CANCELLED;
  }

  /** The owning module closes an open encounter once; a finished one never changes. */
  public boolean canFinishAs(EncounterStatus target) {
    return !finished() && target.finished();
  }
}
