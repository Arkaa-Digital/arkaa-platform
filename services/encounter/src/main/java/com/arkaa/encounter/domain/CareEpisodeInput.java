package com.arkaa.encounter.domain;

import java.util.UUID;

/** A long treatment that groups several encounters of one patient. */
public record CareEpisodeInput(UUID patientId, EpisodeType episodeType) {
  public enum EpisodeType {
    PREGNANCY,
    DIALYSIS,
    CHEMOTHERAPY,
    PHYSIOTHERAPY,
    OTHER
  }

  public CareEpisodeInput {
    if (patientId == null || episodeType == null) {
      throw new IllegalArgumentException("Patient and episode type are required");
    }
  }
}
