package com.arkaa.auth.adapter.out.identity;

import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

public final class DirectoryHttpReader implements IdentityDirectory.ReadAccount {
  private final RestClient client;
  private final Map<UUID, Realm> realms;

  public DirectoryHttpReader(RestClient.Builder builder, Map<UUID, Realm> realms) {
    this.client = builder.build();
    this.realms = Map.copyOf(realms);
  }

  @Override
  public IdentityDirectory.Status read(URI account, UUID tenant) {
    var realm = realms.get(tenant);
    if (realm == null || !realm.accounts().equals(account.resolve("."))) {
      throw new IdentityUnavailable();
    }
    try {
      return client
          .get()
          .uri(account)
          .headers(headers -> headers.setBearerAuth(token(realm)))
          .accept(MediaType.APPLICATION_JSON)
          .exchange((request, response) -> {
            var code = response.getStatusCode().value();
            if (code != 200) {
              return new IdentityDirectory.Status(code, null, false);
            }
            var record = response.bodyTo(JsonNode.class);
            if (record == null
                || !record.path("id").isString()
                || !record.path("enabled").isBoolean()) {
              throw new IdentityUnavailable();
            }
            return new IdentityDirectory.Status(
                code,
                UUID.fromString(record.path("id").asString()),
                record.path("enabled").asBoolean());
          });
    } catch (RestClientException | IllegalArgumentException failure) {
      throw new IdentityUnavailable();
    }
  }

  private String token(Realm realm) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("grant_type", "client_credentials");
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
  }

  public record Realm(URI accounts, URI token, String clientId, String clientSecret) {
    public Realm {
      if (!trustedHttps(accounts)
          || !trustedHttps(token)
          || clientId == null
          || clientId.isBlank()
          || clientSecret == null
          || clientSecret.isBlank()) {
        throw new IllegalArgumentException(
            "Expected an HTTPS identity realm and service credentials");
      }
    }

    private static boolean trustedHttps(URI uri) {
      return uri != null
          && "https".equals(uri.getScheme())
          && uri.getHost() != null
          && uri.getFragment() == null
          && uri.getUserInfo() == null
          && uri.getQuery() == null;
    }

    @Override
    public String toString() {
      return "Identity realm configuration";
    }
  }
}
