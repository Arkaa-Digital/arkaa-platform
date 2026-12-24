package com.arkaa.auth.adapter.out.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withCreatedEntity;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import com.arkaa.auth.application.UserDirectory;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class DirectoryAccountsTest {
  private static final UUID TENANT = new UUID(0, 10);
  private static final UUID OTHER_TENANT = new UUID(0, 12);
  private static final UUID KAVYA = new UUID(0, 11);
  private static final URI TOKEN = URI.create("https://identity.example.test/realms/r/token");
  private static final URI ACCOUNTS =
      URI.create("https://identity.example.test/admin/realms/r/users/");
  private static final String LOCKOUT =
      "https://identity.example.test/admin/realms/r/attack-detection/brute-force/users/";

  private static final String MINE =
      ",\"attributes\":{\"tenant_id\":[\"" + TENANT + "\"]}";
  private static final String THEIRS =
      ",\"attributes\":{\"tenant_id\":[\"" + OTHER_TENANT + "\"]}";

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private final DirectoryAccounts accounts =
      new DirectoryAccounts(
          builder,
          Map.of(TENANT, new DirectoryHttpReader.Realm(ACCOUNTS, TOKEN, "demo-client", "fixture")));

  @Test
  void listsOnlyTheTenantsAccountsWithServiceCredentialsAndNoLockReads() {
    expectToken();
    server
        .expect(
            requestTo(
                "https://identity.example.test/admin/realms/r/users"
                    + "?briefRepresentation=false&q=tenant_id:"
                    + TENANT
                    + "&first=0&max=200"))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer fixture-token"))
        .andRespond(
            withSuccess(
                "[{\"id\":\""
                    + KAVYA
                    + "\",\"username\":\"kavya\",\"firstName\":\"Kavya\",\"lastName\":\"Iyer\","
                    + "\"email\":\"kavya@citycare.example\",\"enabled\":true,"
                    + "\"attributes\":{\"mobile\":[\"9876543210\"],\"tenant_id\":[\""
                    + TENANT
                    + "\"]}},"
                    + "{\"id\":\""
                    + new UUID(0, 21)
                    + "\",\"username\":\"asha\",\"enabled\":true"
                    + THEIRS
                    + "},{\"id\":\""
                    + new UUID(0, 22)
                    + "\",\"username\":\"svc\",\"enabled\":true,"
                    + "\"serviceAccountClientLink\":\"directory\""
                    + MINE
                    + "},{\"id\":\""
                    + new UUID(0, 23)
                    + "\",\"username\":\"nobody\",\"enabled\":true}]",
                MediaType.APPLICATION_JSON));

    var list = accounts.all(TENANT);

    assertEquals(
        List.of(
            new UserDirectory.Account(
                KAVYA, "Kavya Iyer", "kavya", "kavya@citycare.example", null, true, false)),
        list);
    server.verify();
  }

  @Test
  void findAnswersEmptyForAnUnknownUserAndRefusesAMismatchedRecord() {
    expectToken();
    server.expect(requestTo(ACCOUNTS.resolve(KAVYA.toString()))).andRespond(withResourceNotFound());
    assertTrue(accounts.find(TENANT, KAVYA).isEmpty());

    server.reset();
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andRespond(
            withSuccess(
                "{\"id\":\"" + new UUID(0, 99) + "\",\"username\":\"x\",\"enabled\":true}",
                MediaType.APPLICATION_JSON));
    assertThrows(IdentityUnavailable.class, () -> accounts.find(TENANT, KAVYA));
  }

  @Test
  void findReadsTheUserAndLockState() {
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andRespond(
            withSuccess(
                "{\"id\":\""
                    + KAVYA
                    + "\",\"username\":\"kavya\",\"enabled\":false"
                    + MINE
                    + "}",
                MediaType.APPLICATION_JSON));
    server
        .expect(requestTo(LOCKOUT + KAVYA))
        .andRespond(withSuccess("{\"disabled\":false}", MediaType.APPLICATION_JSON));

    var account = accounts.find(TENANT, KAVYA).orElseThrow();

    assertEquals("kavya", account.name());
    assertEquals(false, account.enabled());
    assertEquals(false, account.locked());
    server.verify();
  }

  @Test
  void findAnswersEmptyForAnAccountOfAnotherTenantOrAServiceAccount() {
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andRespond(
            withSuccess(
                "{\"id\":\""
                    + KAVYA
                    + "\",\"username\":\"kavya\",\"enabled\":true"
                    + THEIRS
                    + "}",
                MediaType.APPLICATION_JSON));
    assertTrue(accounts.find(TENANT, KAVYA).isEmpty());

    server.reset();
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andRespond(
            withSuccess(
                "{\"id\":\""
                    + KAVYA
                    + "\",\"username\":\"svc\",\"enabled\":true,"
                    + "\"serviceAccountClientLink\":\"directory\""
                    + MINE
                    + "}",
                MediaType.APPLICATION_JSON));
    assertTrue(accounts.find(TENANT, KAVYA).isEmpty());

    server.reset();
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
    assertThrows(IdentityUnavailable.class, () -> accounts.find(TENANT, KAVYA));
  }

  @Test
  void actionsCallOnlyTheTenantRealmAndSendNoSecret() {
    expectToken();
    server
        .expect(requestTo(ACCOUNTS + KAVYA.toString() + "/execute-actions-email"))
        .andExpect(method(HttpMethod.PUT))
        .andExpect(content().string("[\"UPDATE_PASSWORD\"]"))
        .andRespond(withNoContent());
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andExpect(method(HttpMethod.PUT))
        .andExpect(content().string("{\"enabled\":true}"))
        .andRespond(withNoContent());
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andExpect(method(HttpMethod.PUT))
        .andExpect(content().string("{\"enabled\":false}"))
        .andRespond(withNoContent());
    server
        .expect(requestTo(ACCOUNTS + KAVYA.toString() + "/logout"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(withNoContent());
    expectToken();
    server
        .expect(requestTo(LOCKOUT + KAVYA))
        .andExpect(method(HttpMethod.DELETE))
        .andRespond(withNoContent());

    accounts.apply(TENANT, KAVYA, UserDirectory.Action.PASSWORD_RESET);
    accounts.apply(TENANT, KAVYA, UserDirectory.Action.ENABLE);
    accounts.apply(TENANT, KAVYA, UserDirectory.Action.DISABLE);
    accounts.apply(TENANT, KAVYA, UserDirectory.Action.UNLOCK);
    server.verify();
  }

  @Test
  void disableWhoseSessionsCannotBeEndedSaysTheAccountIsDisabled() {
    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andExpect(method(HttpMethod.PUT))
        .andExpect(content().string("{\"enabled\":false}"))
        .andRespond(withNoContent());
    server
        .expect(requestTo(ACCOUNTS + KAVYA.toString() + "/logout"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(withServerError());

    assertThrows(
        UserDirectory.SessionsNotEnded.class,
        () -> accounts.apply(TENANT, KAVYA, UserDirectory.Action.DISABLE));
    server.verify();
  }

  @Test
  void createPostsADisabledAccountOfTheTenantThatMustSetItsPassword() {
    var user = new UserDirectory.NewUser("Ravi Shah", "ravi", "ravi@citycare.example");
    expectToken();
    server
        .expect(requestTo("https://identity.example.test/admin/realms/r/users"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(
            content()
                .string(
                    "{\"username\":\"ravi\",\"email\":\"ravi@citycare.example\","
                        + "\"firstName\":\"Ravi Shah\",\"enabled\":false,\"emailVerified\":false,"
                        + "\"requiredActions\":[\"UPDATE_PASSWORD\"]"
                        + MINE
                        + "}"))
        .andRespond(withCreatedEntity(ACCOUNTS.resolve(KAVYA.toString())));

    assertEquals(KAVYA, accounts.create(TENANT, user));

    server.reset();
    expectToken();
    server
        .expect(requestTo("https://identity.example.test/admin/realms/r/users"))
        .andRespond(withStatus(HttpStatus.CONFLICT));
    assertThrows(UserDirectory.UserExists.class, () -> accounts.create(TENANT, user));

    server.reset();
    expectToken();
    server
        .expect(requestTo("https://identity.example.test/admin/realms/r/users"))
        .andRespond(
            withCreatedEntity(
                URI.create("https://identity.example.test/admin/realms/other/users/" + KAVYA)));
    assertThrows(UserDirectory.CreatedIncomplete.class, () -> accounts.create(TENANT, user));

    server.reset();
    expectToken();
    server
        .expect(requestTo("https://identity.example.test/admin/realms/r/users"))
        .andRespond(withServerError());
    assertThrows(IdentityUnavailable.class, () -> accounts.create(TENANT, user));
  }

  @Test
  void failuresAndUnknownTenantsAreUnavailable() {
    assertThrows(IdentityUnavailable.class, () -> accounts.all(OTHER_TENANT));
    assertThrows(
        IdentityUnavailable.class,
        () -> accounts.apply(OTHER_TENANT, KAVYA, UserDirectory.Action.UNLOCK));

    expectToken();
    server
        .expect(requestTo(ACCOUNTS.resolve(KAVYA.toString())))
        .andExpect(method(HttpMethod.PUT))
        .andRespond(withServerError());
    assertThrows(
        IdentityUnavailable.class,
        () -> accounts.apply(TENANT, KAVYA, UserDirectory.Action.DISABLE));

    server.reset();
    server.expect(requestTo(TOKEN)).andRespond(withServerError());
    assertThrows(IdentityUnavailable.class, () -> accounts.all(TENANT));
  }

  private void expectToken() {
    server
        .expect(requestTo(TOKEN))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Basic ZGVtby1jbGllbnQ6Zml4dHVyZQ=="))
        .andRespond(
            withSuccess("{\"access_token\":\"fixture-token\"}", MediaType.APPLICATION_JSON));
  }
}
