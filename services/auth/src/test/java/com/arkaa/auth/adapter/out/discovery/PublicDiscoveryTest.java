package com.arkaa.auth.adapter.out.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PublicDiscoveryTest {
  private final List<URI> fetched = new ArrayList<>();
  private final List<InetAddress> destinations = new ArrayList<>();

  private PublicDiscovery discovery(String address, String body) {
    return new PublicDiscovery(
        host -> {
          try {
            return new InetAddress[] {InetAddress.getByName(address)};
          } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
          }
        },
        (uri, destination) -> {
          fetched.add(uri);
          destinations.add(destination);
          return body;
        });
  }

  @Test
  void readsTheOpenIdDiscoveryDocumentFromAPublicAddress() throws IOException {
    var check = discovery("8.8.8.8", "{\"issuer\":\"https://login.example.com/tenant\"}");

    assertTrue(check.test("https://login.example.com/tenant/"));
    assertEquals(
        URI.create("https://login.example.com/tenant/.well-known/openid-configuration"),
        fetched.get(0));
    assertEquals(List.of(InetAddress.getByName("8.8.8.8")), destinations);
  }

  @Test
  void readsSamlMetadataAsGiven() {
    var check = discovery("8.8.8.8", "<md:EntityDescriptor entityID=\"x\"/>");

    assertTrue(check.test("https://idp.example.com/saml/metadata"));
    assertEquals(URI.create("https://idp.example.com/saml/metadata"), fetched.get(0));
  }

  @Test
  void refusesInternalAddressesWithoutFetching() {
    for (var internal :
        List.of(
            "127.0.0.1",
            "10.1.2.3",
            "172.16.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "::1",
            "fd00::1",
            "fe80::1",
            "::ffff:10.0.0.1",
            "::10.0.0.1",
            "64:ff9b::10.0.0.1",
            "2002:a00:1::",
            "2001:db8::1",
            "2001:0:4136:e378:8000:63bf:3fff:fdd2")) {
      assertFalse(discovery(internal, "{\"issuer\":\"x\"}").test("https://idp.example.com"));
    }
    assertTrue(fetched.isEmpty());
  }

  @Test
  void refusesPlainHttpCredentialsAndQueries() {
    assertNull(PublicDiscovery.discoveryAddress("http://idp.example.com"));
    assertNull(PublicDiscovery.discoveryAddress("https://user:pass@idp.example.com"));
    assertNull(PublicDiscovery.discoveryAddress("https://idp.example.com/?next=x"));
    assertNull(PublicDiscovery.discoveryAddress(null));
    assertFalse(discovery("8.8.8.8", "{}").test("http://idp.example.com"));
  }

  @Test
  void failsWhenTheDocumentIsMissingOrUnreadable() {
    assertFalse(discovery("8.8.8.8", null).test("https://idp.example.com"));
    assertFalse(discovery("8.8.8.8", "<html>login</html>").test("https://idp.example.com"));
    var failing =
        new PublicDiscovery(
            host -> new InetAddress[] {InetAddress.getLoopbackAddress()},
            (uri, destination) -> {
              throw new IOException("unreachable");
            });
    assertFalse(failing.test("https://idp.example.com"));
    var unresolved =
        new PublicDiscovery(
            host -> new InetAddress[0],
            (uri, destination) -> {
              throw new IOException("unreachable");
            });
    assertFalse(unresolved.test("https://idp.example.com"));
  }

  @Test
  void fetchFailureIsAFailedTest() {
    var check =
        new PublicDiscovery(
            host -> {
              try {
                return new InetAddress[] {InetAddress.getByName("8.8.4.4")};
              } catch (IOException impossible) {
                throw new IllegalStateException(impossible);
              }
            },
            (uri, destination) -> {
              throw new IOException("timeout");
            });
    assertFalse(check.test("https://idp.example.com"));
  }
}
