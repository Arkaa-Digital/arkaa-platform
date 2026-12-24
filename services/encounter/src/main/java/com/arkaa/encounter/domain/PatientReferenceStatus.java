package com.arkaa.encounter.domain;

/**
 * Status of a patient as known from patient events, in the order it can only move forward: a later
 * event never returns a patient to an earlier status, so repeated and out-of-order events converge.
 */
public enum PatientReferenceStatus {
  ACTIVE,
  INACTIVE,
  DECEASED,
  MERGED
}
