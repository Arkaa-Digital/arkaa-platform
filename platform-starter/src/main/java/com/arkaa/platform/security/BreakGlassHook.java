package com.arkaa.platform.security;

import com.arkaa.kernel.domain.PatientRef;

/** Entry point for the owning IAM workflow to re-authenticate and audit emergency access. */
@FunctionalInterface
public interface BreakGlassHook {
  void requestAccess(
      RequestDataScope requester, PatientRef patient, String reasonCode, String justification);
}
