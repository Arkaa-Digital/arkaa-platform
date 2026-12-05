package com.arkaa.kernel.domain;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/** RFC 9562 UUIDs ordered by Unix millisecond, with random bits within a millisecond. */
public final class UuidV7 {
  private static final SecureRandom RANDOM = new SecureRandom();
  private final Clock clock;

  public UuidV7() {
    this(Clock.systemUTC());
  }

  public UuidV7(Clock clock) {
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public UUID generate() {
    long millis = clock.millis();
    if (millis < 0 || millis >= (1L << 48)) {
      throw new IllegalStateException("Clock is outside the UUID v7 timestamp range");
    }
    long most = (millis << 16) | 0x7000L | (RANDOM.nextLong() & 0xfffL);
    long least = (RANDOM.nextLong() & 0x3fff_ffff_ffff_ffffL) | Long.MIN_VALUE;
    return new UUID(most, least);
  }
}
