package com.arkaa.practitioner.application;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public final class AssignmentPolicy {
  private AssignmentPolicy() {}

  public static void check(Request request, boolean verifiedDepartment, Credential credential) {
    if (!verifiedDepartment
        || credential == null
        || !credential.approved()
        || !credential.tenant().equals(request.tenant())
        || !credential.facility().equals(request.facility())
        || !credential.practitioner().equals(request.practitioner())
        || !credential.approval().equals(request.approval())
        || request.from().isBefore(credential.from())
        || request.through().isAfter(credential.through())) {
      throw new Unverified();
    }
  }

  public record Request(
      UUID tenant,
      UUID facility,
      UUID department,
      UUID practitioner,
      UUID approval,
      LocalDate from,
      LocalDate through) {
    public Request {
      Objects.requireNonNull(tenant);
      Objects.requireNonNull(facility);
      Objects.requireNonNull(department);
      Objects.requireNonNull(practitioner);
      Objects.requireNonNull(approval);
      Objects.requireNonNull(from);
      Objects.requireNonNull(through);
      if (through.isBefore(from)) {
        throw new IllegalArgumentException("Assignment validity dates are out of order");
      }
    }
  }

  public record Credential(
      UUID tenant,
      UUID facility,
      UUID practitioner,
      UUID approval,
      boolean approved,
      LocalDate from,
      LocalDate through) {
    public Credential {
      Objects.requireNonNull(tenant);
      Objects.requireNonNull(facility);
      Objects.requireNonNull(practitioner);
      Objects.requireNonNull(approval);
      Objects.requireNonNull(from);
      Objects.requireNonNull(through);
      if (through.isBefore(from)) {
        throw new IllegalArgumentException("Credential validity dates are out of order");
      }
    }
  }

  public static final class Unverified extends RuntimeException {
    public Unverified() {
      super("The department assignment or credential approval could not be verified");
    }
  }
}
