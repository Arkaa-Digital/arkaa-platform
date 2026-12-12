package com.arkaa.auth.adapter.out.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class DirectoryHttpReaderTest {
  private static final UUID TENANT = new UUID(0, 10);
  private static final UUID SUBJECT = new UUID(0, 11);
  private static final URI TOKEN = URI.create("https://identity.example.test/token");
  private static final URI ACCOUNTS = URI.create("https://identity.example.test/accounts/");

  @Test
  void usesServiceCredentialsAndReadsTheSelectedAccount() {
    var client = RestClient.builder();
    var server = MockRestServiceServer.bindTo(client).build();
    server
        .expect(requestTo(TOKEN))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Basic ZGVtby1jbGllbnQ6Zml4dHVyZQ=="))
        .andRespond(
            withSuccess("{\"access_token\":\"fixture-token\"}", MediaType.APPLICATION_JSON));
    server
        .expect(requestTo(ACCOUNTS.resolve(SUBJECT.toString())))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer fixture-token"))
        .andRespond(
            withSuccess(
                "{\"id\":\"" + SUBJECT + "\",\"enabled\":false}", MediaType.APPLICATION_JSON));
    var reader =
        new DirectoryHttpReader(
            client,
            Map.of(
                TENANT, new DirectoryHttpReader.Realm(ACCOUNTS, TOKEN, "demo-client", "fixture")));
    assertEquals(
        new IdentityDirectory.Status(200, SUBJECT, false),
        reader.read(ACCOUNTS.resolve(SUBJECT.toString()), TENANT));
    assertThrows(
        IdentityUnavailable.class,
        () ->
            reader.read(
                URI.create("https://other.example.test/accounts/").resolve(SUBJECT.toString()),
                TENANT));
    server.verify();
  }
}
