package com.arkaa.notification.application.port.out;

import java.util.Objects;

public interface NotificationProviderPort {
  /** Submits a rendered message and returns a provider receipt for the accepted submission. */
  String send(Message message);

  enum Channel {
    SMS,
    WHATSAPP,
    EMAIL
  }

  record Message(Channel channel, String recipient, String subject, String body) {
    public Message {
      Objects.requireNonNull(channel, "channel");
      Objects.requireNonNull(recipient, "recipient");
      Objects.requireNonNull(body, "body");
    }
  }
}
