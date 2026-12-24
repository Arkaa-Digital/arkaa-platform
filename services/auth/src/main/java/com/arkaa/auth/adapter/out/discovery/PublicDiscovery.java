package com.arkaa.auth.adapter.out.discovery;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;

/**
 * Tests a single sign-on provider by fetching its public discovery document (OpenID Connect) or
 * metadata (SAML). Only HTTPS addresses whose every resolved address is public are fetched; no
 * redirect is followed, the read is bounded and no response content is kept or logged.
 */
public final class PublicDiscovery implements Predicate<String> {
  static final int MAX_BYTES = 256 * 1024;
  static final long TOTAL_SECONDS = 10;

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
    String fetch(URI address, InetAddress destination) throws IOException, InterruptedException;
  }

  @Override
  public boolean test(String issuer) {
    var address = discoveryAddress(issuer);
    var destination = address == null ? null : publicDestination(address.getHost());
    if (destination == null) {
      return false;
    }
    try {
      var body = fetcher.fetch(address, destination);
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

  private InetAddress publicDestination(String host) {
    InetAddress[] addresses = resolver.apply(host);
    if (addresses == null || addresses.length == 0) {
      return null;
    }
    for (var address : addresses) {
      if (address == null || !isPublic(address)) {
        return null;
      }
    }
    return addresses[0];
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
    if (address instanceof Inet6Address ipv6) {
      int first = raw[0] & 0xff;
      int second = raw[1] & 0xff;
      if (ipv6.isIPv4CompatibleAddress()
          || (Arrays.equals(raw, 0, 10, new byte[10], 0, 10)
              && raw[10] == (byte) 0xff
              && raw[11] == (byte) 0xff)) {
        return embeddedPublic(raw, 12);
      }
      if (first == 0x20 && second == 0x02) {
        return embeddedPublic(raw, 2);
      }
      if (first == 0
          && second == 0x64
          && raw[2] == (byte) 0xff
          && raw[3] == (byte) 0x9b
          && Arrays.equals(raw, 4, 12, new byte[8], 0, 8)) {
        return embeddedPublic(raw, 12);
      }
      // Global unicast only; 2001:db8::/32 is documentation and Teredo (2001::/32) hides an IPv4.
      return (first & 0xe0) == 0x20
          && !(first == 0x20 && second == 0x01 && raw[2] == 0x0d && raw[3] == (byte) 0xb8)
          && !(first == 0x20 && second == 0x01 && raw[2] == 0 && raw[3] == 0);
    }
    return false;
  }

  private static boolean embeddedPublic(byte[] raw, int offset) {
    try {
      return isPublic(InetAddress.getByAddress(Arrays.copyOfRange(raw, offset, offset + 4)));
    } catch (UnknownHostException impossible) {
      return false;
    }
  }

  private static InetAddress[] resolve(String host) {
    try {
      return InetAddress.getAllByName(host);
    } catch (UnknownHostException unknown) {
      return new InetAddress[0];
    }
  }

  private static Fetcher http() {
    return (address, destination) -> {
      var connection =
          ConnectionConfig.custom()
              .setConnectTimeout(Timeout.ofSeconds(3))
              .setSocketTimeout(Timeout.ofSeconds(5))
              .build();
      var manager =
          PoolingHttpClientConnectionManagerBuilder.create()
              .setDefaultConnectionConfig(connection)
              .build();
      // The route uses the checked address while TLS and HTTP retain the original host name.
      var target = new HttpHost("https", destination, address.getHost(), address.getPort());
      try (var client =
          HttpClients.custom()
              .setConnectionManager(manager)
              .disableRedirectHandling()
              .disableAutomaticRetries()
              .build()) {
        var request = new HttpGet(address);
        // Bounds the whole exchange: a server that sends slowly is cut off after the deadline.
        CompletableFuture.delayedExecutor(TOTAL_SECONDS, TimeUnit.SECONDS).execute(request::cancel);
        var response = client.executeOpen(target, request, null);
        try {
          var entity = response.getEntity();
          if (response.getCode() != 200 || entity == null) {
            return null;
          }
          byte[] read = entity.getContent().readNBytes(MAX_BYTES + 1);
          return read.length > MAX_BYTES ? null : new String(read, StandardCharsets.UTF_8);
        } finally {
          client.close(CloseMode.IMMEDIATE);
          response.close();
        }
      }
    };
  }
}
