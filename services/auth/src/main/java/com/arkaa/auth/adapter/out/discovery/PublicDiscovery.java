package com.arkaa.auth.adapter.out.discovery;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Tests a single sign-on provider by fetching its public discovery document (OpenID Connect) or
 * metadata (SAML). Only HTTPS addresses whose every resolved address is public are fetched; no
 * redirect is followed, the read is bounded and no response content is kept or logged.
 */
public final class PublicDiscovery implements Predicate<String> {
  static final int MAX_BYTES = 256 * 1024;

  private final Function<String, InetAddress[]> resolver;
  private final Fetcher fetcher;

  public PublicDiscovery() {
    this(PublicDiscovery::resolve, PublicDiscovery.http());
  }

  PublicDiscovery(Function<String, InetAddress[]> resolver, Fetcher fetcher) {
    this.resolver = resolver;
    this.fetcher = fetcher;
  }

  @FunctionalInterface
  interface Fetcher {
    /** Returns the body when the status is 200 and the body fits the limit, otherwise null. */
    String fetch(URI address) throws IOException, InterruptedException;
  }

  @Override
  public boolean test(String issuer) {
    var address = discoveryAddress(issuer);
    if (address == null || !publicHost(address.getHost())) {
      return false;
    }
    try {
      var body = fetcher.fetch(address);
      return body != null && (body.contains("\"issuer\"") || body.contains("EntityDescriptor"));
    } catch (IOException failed) {
      return false;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  static URI discoveryAddress(String issuer) {
    try {
      var uri = issuer == null ? null : new URI(issuer);
      if (uri == null
          || !"https".equals(uri.getScheme())
          || uri.getHost() == null
          || uri.getUserInfo() != null
          || uri.getRawQuery() != null
          || uri.getRawFragment() != null) {
        return null;
      }
      var path = uri.getPath() == null ? "" : uri.getPath();
      if (path.endsWith(".xml") || path.contains("metadata")) {
        return uri;
      }
      var base = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
      return new URI(
          "https",
          null,
          uri.getHost(),
          uri.getPort(),
          base + "/.well-known/openid-configuration",
          null,
          null);
    } catch (java.net.URISyntaxException invalid) {
      return null;
    }
  }

  boolean publicHost(String host) {
    InetAddress[] addresses = resolver.apply(host);
    if (addresses == null || addresses.length == 0) {
      return false;
    }
    for (var address : addresses) {
      if (!isPublic(address)) {
        return false;
      }
    }
    return true;
  }

  static boolean isPublic(InetAddress address) {
    if (address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()) {
      return false;
    }
    byte[] raw = address.getAddress();
    if (address instanceof Inet4Address) {
      int first = raw[0] & 0xff;
      int second = raw[1] & 0xff;
      return first != 0
          && !(first == 100 && second >= 64 && second <= 127)
          && !(first == 192 && second == 0 && (raw[2] & 0xff) == 0)
          && !(first == 198 && (second == 18 || second == 19))
          && first < 224;
    }
    if (address instanceof Inet6Address) {
      int first = raw[0] & 0xff;
      boolean mappedV4 = true;
      for (int i = 0; i < 10; i++) {
        mappedV4 &= raw[i] == 0;
      }
      if (mappedV4 && (raw[10] & 0xff) == 0xff && (raw[11] & 0xff) == 0xff) {
        try {
          return isPublic(
              InetAddress.getByAddress(new byte[] {raw[12], raw[13], raw[14], raw[15]}));
        } catch (UnknownHostException impossible) {
          return false;
        }
      }
      return (first & 0xfe) != 0xfc;
    }
    return false;
  }

  private static InetAddress[] resolve(String host) {
    try {
      return InetAddress.getAllByName(host);
    } catch (UnknownHostException unknown) {
      return new InetAddress[0];
    }
  }

  private static Fetcher http() {
    var client =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    return address -> {
      var request = HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(5)).GET().build();
      var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
      try (InputStream body = response.body()) {
        if (response.statusCode() != 200) {
          return null;
        }
        byte[] read = body.readNBytes(MAX_BYTES + 1);
        return read.length > MAX_BYTES
            ? null
            : new String(read, java.nio.charset.StandardCharsets.UTF_8);
      }
    };
  }
}
