package com.arkaa.order.domain;

/**
 * Status of an encounter as known from encounter events. A finished encounter never reopens, so
 * repeated and out-of-order events converge.
 */
public enum EncounterReferenceStatus {
  OPEN,
  FINISHED
}
