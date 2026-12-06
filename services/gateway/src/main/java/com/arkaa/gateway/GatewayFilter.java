package com.arkaa.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

final class GatewayFilter extends OncePerRequestFilter {
  private static final String TENANT = "X-Tenant-Id";
  private static final String TRACE = "traceparent";
  private static final Pattern VERIFY =
      Pattern.compile("/api/document/v1/verifications/[A-Za-z0-9_-]{20}");
  private static final Pattern TRACE_FORMAT =
      Pattern.compile("00-(?!0{32}-)[a-f0-9]{32}-(?!0{16}-)[a-f0-9]{16}-[a-f0-9]{2}");
  private static final JsonMapper JSON = new JsonMapper();
  private final GatewaySettings settings;
  private final Counter counter;

  GatewayFilter(GatewaySettings settings, Counter counter) {
    this.settings = settings;
    this.counter = counter;
  }

  @FunctionalInterface
  interface Counter {
    /** Increment an atomic counter that expires one minute after its first request. */
    Long increment(String key);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String trace = trace(request, response);
    boolean publicRoute =
        "GET".equals(request.getMethod()) && VERIFY.matcher(request.getRequestURI()).matches();
    String host;
    String address;
    try {
      address = literal(request.getRemoteAddr());
      host = request.getServerName();
      if (settings.trustedIngress().contains(address)) {
        address = literal(single(request, "X-Forwarded-For"));
        host = single(request, "X-Forwarded-Host");
      }
      host = host.toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException failure) {
      problem(request, response, HttpStatus.BAD_REQUEST, "GATEWAY-INGRESS-INVALID");
      return;
    }

    UUID hostTenant = settings.tenantHosts().get(host);
    if (hostTenant == null && (publicRoute || !settings.tokenHosts().contains(host))) {
      problem(request, response, HttpStatus.FORBIDDEN, "GATEWAY-HOST-DENIED");
      return;
    }
    UUID tenant = hostTenant;
    if (!publicRoute) {
      var authentication = SecurityContextHolder.getContext().getAuthentication();
      if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) {
        problem(request, response, HttpStatus.UNAUTHORIZED, "GATEWAY-TOKEN-REQUIRED");
        return;
      }
      tenant = tokenTenant(jwt);
      if (tenant == null
          || (hostTenant != null && !hostTenant.equals(tenant))
          || !tenantHeaderMatches(request, tenant)) {
        problem(request, response, HttpStatus.FORBIDDEN, "GATEWAY-TENANT-DENIED");
        return;
      }
    }

    String key = publicRoute ? "gateway:verification:" + address : "gateway:tenant:" + tenant;
    int limit =
        publicRoute ? settings.publicRequestsPerMinute() : settings.tenantRequestsPerMinute();
    Long count;
    try {
      count = counter.increment(key);
    } catch (RuntimeException failure) {
      count = null;
    }
    if (count == null) {
      problem(request, response, HttpStatus.SERVICE_UNAVAILABLE, "GATEWAY-LIMIT-UNAVAILABLE");
    } else if (count > limit) {
      problem(request, response, HttpStatus.TOO_MANY_REQUESTS, "GATEWAY-RATE-LIMITED");
    } else {
      chain.doFilter(new RoutedRequest(request, tenant.toString(), trace, publicRoute), response);
    }
  }

  private static boolean tenantHeaderMatches(HttpServletRequest request, UUID tenant) {
    var values = request.getHeaders(TENANT);
    return !values.hasMoreElements()
        || (tenant.toString().equalsIgnoreCase(values.nextElement()) && !values.hasMoreElements());
  }

  private static UUID tokenTenant(JwtAuthenticationToken jwt) {
    Object value = jwt.getToken().getClaim("tenant_id");
    try {
      return value instanceof String id ? UUID.fromString(id) : null;
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  private static String literal(String address) {
    return InetAddress.ofLiteral(address).getHostAddress();
  }

  private static String single(HttpServletRequest request, String name) {
    var values = request.getHeaders(name);
    if (!values.hasMoreElements()) {
      throw new IllegalArgumentException("Missing ingress header");
    }
    String value = values.nextElement();
    if (values.hasMoreElements() || value.isBlank() || value.contains(",")) {
      throw new IllegalArgumentException("Invalid ingress header");
    }
    return value;
  }

  static void problem(
      HttpServletRequest request, HttpServletResponse response, HttpStatus status, String code)
      throws IOException {
    trace(request, response);
    response.setStatus(status.value());
    if (status == HttpStatus.UNAUTHORIZED) response.setHeader("WWW-Authenticate", "Bearer");
    response.setContentType("application/problem+json");
    JSON.writeValue(
        response.getWriter(),
        Map.of(
            "type",
            "about:blank",
            "title",
            status.getReasonPhrase(),
            "status",
            status.value(),
            "code",
            code));
  }

  private static String trace(HttpServletRequest request, HttpServletResponse response) {
    String trace = response.getHeader(TRACE);
    if (trace == null) {
      var values = request.getHeaders(TRACE);
      trace = values.hasMoreElements() ? values.nextElement() : "";
      if (values.hasMoreElements() || !TRACE_FORMAT.matcher(trace).matches()) {
        trace =
            "00-"
                + UUID.randomUUID().toString().replace("-", "")
                + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 16)
                + "-00";
      }
      response.setHeader(TRACE, trace);
    }
    return trace;
  }

  private static final class RoutedRequest extends HttpServletRequestWrapper {
    private final String tenant;
    private final String trace;
    private final boolean anonymous;

    RoutedRequest(HttpServletRequest request, String tenant, String trace, boolean anonymous) {
      super(request);
      this.tenant = tenant;
      this.trace = trace;
      this.anonymous = anonymous;
    }

    @Override
    public String getHeader(String name) {
      if (TENANT.equalsIgnoreCase(name)) return tenant;
      if (TRACE.equalsIgnoreCase(name)) return trace;
      return stripped(name) ? null : super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
      if (TENANT.equalsIgnoreCase(name) || TRACE.equalsIgnoreCase(name)) {
        return Collections.enumeration(java.util.List.of(getHeader(name)));
      }
      return stripped(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
      var names = new LinkedHashSet<String>();
      super.getHeaderNames()
          .asIterator()
          .forEachRemaining(name -> {
            if (!stripped(name)
                && !name.equalsIgnoreCase(TENANT)
                && !name.equalsIgnoreCase(TRACE)) {
              names.add(name);
            }
          });
      names.add(TENANT);
      names.add(TRACE);
      return Collections.enumeration(names);
    }

    private boolean stripped(String name) {
      String lower = name.toLowerCase(Locale.ROOT);
      return lower.equals("forwarded")
          || lower.startsWith("x-forwarded-")
          || (anonymous && lower.equals("authorization"))
          || (lower.equals("tracestate") && !trace.equals(super.getHeader(TRACE)));
    }
  }
}
