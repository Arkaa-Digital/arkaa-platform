package com.arkaa.platform.events;

@FunctionalInterface
public interface EventPublisher {
  /** Records a publication in the caller's transaction. */
  void publish(EventEnvelope event);
}
