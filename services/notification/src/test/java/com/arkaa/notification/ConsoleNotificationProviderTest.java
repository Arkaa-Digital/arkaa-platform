package com.arkaa.notification;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.arkaa.notification.adapter.out.console.ConsoleNotificationProvider;
import com.arkaa.notification.application.port.out.NotificationProviderPort;
import com.arkaa.notification.application.port.out.NotificationProviderPort.Channel;
import com.arkaa.notification.application.port.out.NotificationProviderPort.Message;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ConsoleNotificationProviderTest {
  @ParameterizedTest
  @EnumSource(Channel.class)
  void acknowledgesEachChannelWithoutLoggingMessageContent(Channel channel) {
    var output = new ByteArrayOutputStream();
    try (var console = new PrintStream(output, true, UTF_8)) {
      NotificationProviderPort provider = new ConsoleNotificationProvider(console);
      var receipt =
          provider.send(
              new Message(channel, "recipient@example.invalid", "Subject fixture", "Body fixture"));
      var line = output.toString(UTF_8);
      assertEquals(
          "Simulated notification " + channel + " " + receipt + System.lineSeparator(), line);
      assertFalse(receipt.isBlank());
      assertFalse(line.contains("recipient@example.invalid"));
      assertFalse(line.contains("Subject fixture"));
      assertFalse(line.contains("Body fixture"));
    }
  }
}
