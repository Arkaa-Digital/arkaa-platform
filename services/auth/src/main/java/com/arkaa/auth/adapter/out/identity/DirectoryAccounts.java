package com.arkaa.auth.adapter.out.identity;

import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import com.arkaa.auth.application.UserDirectory;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/**
 * The tenant's account directory over HTTPS with the service credential of the tenant's realm. Only
 * the realm configured for the tenant is ever called, so accounts of another tenant are never read
 * or changed. No password, credential or session data is requested or kept; a failure of the
 * directory answers {@link IdentityUnavailable} and changes nothing here.
 */
public final class DirectoryAccounts implements UserDirectory.Accounts {
  /** Upper bound of accounts read for one tenant list; above it the list is refused. */
  static final int MAX_ACCOUNTS = 2000;

  private static final int BATCH = 200;

  private final RestClient client;
  private final Map<UUID, DirectoryHttpReader.Realm> realms;

  public DirectoryAccounts(
      RestClient.Builder builder, Map<UUID, DirectoryHttpReader.Realm> realms) {
    this.client = builder.build();
    this.realms = Map.copyOf(realms);
  }

  @Override
  public List<UserDirectory.Account> all(UUID tenant) {
    var realm = realm(tenant);
    var token = token(realm);
    var accounts = new ArrayList<UserDirectory.Account>();
    try {
      for (int first = 0; ; first += BATCH) {
        var page =
            client
                .get()
                .uri(
                    collection(realm)
                        + "?briefRepresentation=false&first="
                        + first
                        + "&max="
                        + BATCH)
                .headers(headers -> headers.setBearerAuth(token))
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(JsonNode.class);
        if (page == null || !page.isArray()) {
          throw new IdentityUnavailable();
        }
        for (var record : page) {
          var id = id(record);
          accounts.add(account(record, locked(realm, token, id)));
        }
        if (accounts.size() > MAX_ACCOUNTS) {
          throw new IdentityUnavailable();
        }
        if (page.size() < BATCH) {
          return List.copyOf(accounts);
        }
      }
    } catch (RestClientException | IllegalArgumentException failure) {
      throw new IdentityUnavailable();
    }
  }

  @Override
  public Optional<UserDirectory.Account> find(UUID tenant, UUID id) {
    Objects.requireNonNull(id);
    var realm = realm(tenant);
    var token = token(realm);
    try {
      var record =
          client
              .get()
              .uri(realm.accounts().resolve(id.toString()))
              .headers(headers -> headers.setBearerAuth(token))
              .accept(MediaType.APPLICATION_JSON)
              .exchange((request, response) -> {
                var code = response.getStatusCode().value();
                if (code == 404) {
                  return null;
                }
                if (code != 200) {
                  throw new IdentityUnavailable();
                }
                return response.bodyTo(JsonNode.class);
              });
      if (record == null) {
        return Optional.empty();
      }
      if (!id.equals(id(record))) {
        throw new IdentityUnavailable();
      }
      return Optional.of(account(record, locked(realm, token, id)));
    } catch (RestClientException | IllegalArgumentException failure) {
      throw new IdentityUnavailable();
    }
  }

  @Override
  public void apply(UUID tenant, UUID id, UserDirectory.Action action) {
    Objects.requireNonNull(id);
    Objects.requireNonNull(action);
    var realm = realm(tenant);
    var token = token(realm);
    var account = realm.accounts().resolve(id.toString());
    try {
      RestClient.RequestHeadersSpec<?> request =
          switch (action) {
            case PASSWORD_RESET ->
                client
                    .put()
                    .uri(account + "/execute-actions-email")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(List.of("UPDATE_PASSWORD"));
            case ENABLE ->
                client
                    .put()
                    .uri(account)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("enabled", true));
            case DISABLE ->
                client
                    .put()
                    .uri(account)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("enabled", false));
            case UNLOCK -> client.delete().uri(lockout(realm, id));
            case CREATE -> throw new IllegalArgumentException("Create is not an account action");
          };
      request
          .headers(headers -> headers.setBearerAuth(token))
          .retrieve()
          .onStatus(
              HttpStatusCode::isError,
              (req, response) -> {
                throw new IdentityUnavailable();
              })
          .toBodilessEntity();
    } catch (RestClientException failure) {
      throw new IdentityUnavailable();
    }
  }

  @Override
  public UUID create(UUID tenant, UserDirectory.NewUser user) {
    Objects.requireNonNull(user);
    var realm = realm(tenant);
    var token = token(realm);
    var record = new LinkedHashMap<String, Object>();
    record.put("username", user.username());
    record.put("email", user.email());
    record.put("firstName", user.name());
    record.put("enabled", true);
    record.put("emailVerified", false);
    record.put("requiredActions", List.of("UPDATE_PASSWORD"));
    try {
      var location =
          client
              .post()
              .uri(collection(realm))
              .headers(headers -> headers.setBearerAuth(token))
              .contentType(MediaType.APPLICATION_JSON)
              .body(record)
              .exchange((request, response) -> {
                var code = response.getStatusCode().value();
                if (code == 409) {
                  throw new UserDirectory.UserExists();
                }
                if (code != 201) {
                  throw new IdentityUnavailable();
                }
                return response.getHeaders().getLocation();
              });
      if (location == null) {
        throw new IdentityUnavailable();
      }
      var path = location.getPath();
      var id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
      if (!realm.accounts().resolve(id.toString()).getPath().equals(path)) {
        throw new IdentityUnavailable();
      }
      return id;
    } catch (RestClientException | IllegalArgumentException failure) {
      throw new IdentityUnavailable();
    }
  }

  private boolean locked(DirectoryHttpReader.Realm realm, String token, UUID id) {
    var status =
        client
            .get()
            .uri(lockout(realm, id))
            .headers(headers -> headers.setBearerAuth(token))
            .accept(MediaType.APPLICATION_JSON)
            .retrieve()
            .body(JsonNode.class);
    if (status == null || !status.path("disabled").isBoolean()) {
      throw new IdentityUnavailable();
    }
    return status.path("disabled").asBoolean();
  }

  private DirectoryHttpReader.Realm realm(UUID tenant) {
    var realm = realms.get(Objects.requireNonNull(tenant));
    if (realm == null) {
      throw new IdentityUnavailable();
    }
    return realm;
  }

  /** The account collection without the trailing slash of the configured account base. */
  private static String collection(DirectoryHttpReader.Realm realm) {
    var base = realm.accounts().toString();
    return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
  }

  private static URI lockout(DirectoryHttpReader.Realm realm, UUID id) {
    return realm.accounts().resolve("../attack-detection/brute-force/users/" + id);
  }

  private static UUID id(JsonNode record) {
    if (!record.path("id").isString()) {
      throw new IdentityUnavailable();
    }
    return UUID.fromString(record.path("id").asString());
  }

  private static UserDirectory.Account account(JsonNode record, boolean locked) {
    var username = record.path("username").asString("");
    var email = record.path("email").asString("");
    if (username.isBlank() || !record.path("enabled").isBoolean()) {
      throw new IdentityUnavailable();
    }
    var name =
        (record.path("firstName").asString("") + " " + record.path("lastName").asString(""))
            .strip();
    return new UserDirectory.Account(
        id(record),
        name.isEmpty() ? username : name,
        username,
        email,
        null,
        record.path("enabled").asBoolean(),
        locked);
  }

  private String token(DirectoryHttpReader.Realm realm) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("grant_type", "client_credentials");
    try {
      var result =
          client
              .post()
              .uri(realm.token())
              .headers(headers -> headers.setBasicAuth(realm.clientId(), realm.clientSecret()))
              .contentType(MediaType.APPLICATION_FORM_URLENCODED)
              .body(form)
              .retrieve()
              .body(JsonNode.class);
      if (result == null || result.path("access_token").asString("").isBlank()) {
        throw new IdentityUnavailable();
      }
      return result.path("access_token").asString();
    } catch (RestClientException failure) {
      throw new IdentityUnavailable();
    }
  }
}
