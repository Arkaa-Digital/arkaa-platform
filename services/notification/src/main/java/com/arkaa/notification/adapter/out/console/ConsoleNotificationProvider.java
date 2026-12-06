package com.arkaa.notification.adapter.out.console;

import com.arkaa.notification.application.port.out.NotificationProviderPort;
import java.io.PrintStream;
import java.util.Objects;
import java.util.UUID;

/** Simulates submission and records only the channel and a synthetic receipt. */
public final class ConsoleNotificationProvider implements NotificationProviderPort {
  private final PrintStream console;

  public ConsoleNotificationProvider(PrintStream console) {
    this.console = Objects.requireNonNull(console, "console");
  }

  @Override
  public String send(Message message) {
    var receipt = UUID.randomUUID().toString();
    console.println("Simulated notification " + message.channel() + " " + receipt);
    return receipt;
  }
}
