package com.arkaa.compact.runtime;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnProperty("arkaa.compact.manifest")
public class CompactServiceController {
  private static final int MAX_BODY = 2 * 1024 * 1024;
  private static final List<String> REQUEST_HEADERS =
      List.of(
          "Authorization",
          "X-Tenant-Id",
          "X-Facility-Id",
          "X-Facility-Token",
          "X-Correlation-Id",
          "Idempotency-Key",
          // CORE-049: an export page must reach the service with its export id, which checks it
          // with the audit service; dropped here, the page would be served as a plain list.
          "X-Export-Id",
          "If-Match",
          "If-None-Match",
          "Content-Type",
          "Accept");
  private static final List<String> RESPONSE_HEADERS =
      List.of(
          "Content-Type", "Cache-Control", "ETag", "Location", "Retry-After", "WWW-Authenticate");

  private final CompactRuntime runtime;

  CompactServiceController(CompactRuntime runtime) {
    this.runtime = runtime;
  }

  public boolean servesIdentity() {
    return runtime.port("auth") >= 0;
  }

  public ResponseEntity<byte[]> identitySession(HttpServletRequest request) {
    return route("auth", request);
  }

  /** The patient service keeps its unprefixed paths (CORE-040); 404 when PAT is not deployed. */
  @RequestMapping({"/api/v1/patients", "/api/v1/patients/**"})
  ResponseEntity<byte[]> patients(HttpServletRequest request) {
    return route("patient", request);
  }

  @RequestMapping("/api/v1/audit/**")
  ResponseEntity<byte[]> audit(HttpServletRequest request) {
    return route("audit", request);
  }

  /**
   * Identity administration of the auth service (CORE-035, CORE-042, WEB-031): settings, user
   * directory and identity providers keep their unprefixed paths (CORE-050); the auth service
   * checks every permission itself; 404 when IAM is not deployed.
   */
  @RequestMapping("/api/v1/identity/**")
  ResponseEntity<byte[]> identity(HttpServletRequest request) {
    return route("auth", request);
  }

  @RequestMapping("/api/{module:auth|organisation|configuration|workflow}/**")
  ResponseEntity<byte[]> route(@PathVariable String module, HttpServletRequest request) {
    int port = runtime.port(module);
    if (port < 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    String uri = request.getRequestURI();
    if (request.getQueryString() != null) {
      uri += "?" + request.getQueryString();
    }
    try {
      byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
      if (body.length > MAX_BODY) {
        throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
      }
      var outbound =
          HttpRequest.newBuilder(URI.create(runtime.address(port) + uri))
              .timeout(Duration.ofSeconds(15))
              .method(
                  request.getMethod(),
                  body.length == 0
                      ? HttpRequest.BodyPublishers.noBody()
                      : HttpRequest.BodyPublishers.ofByteArray(body));
      for (String name : REQUEST_HEADERS) {
        var values = request.getHeaders(name);
        while (values.hasMoreElements()) {
          outbound.header(name, values.nextElement());
        }
      }
      var response =
          runtime.client().send(outbound.build(), HttpResponse.BodyHandlers.ofInputStream());
      try (var data = response.body()) {
        byte[] content = data.readNBytes(MAX_BODY + 1);
        if (content.length > MAX_BODY) {
          throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
        var headers = new HttpHeaders();
        for (String name : RESPONSE_HEADERS) {
          response.headers().allValues(name).forEach(value -> headers.add(name, value));
        }
        return ResponseEntity.status(response.statusCode()).headers(headers).body(content);
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    } catch (IOException failure) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }
  }
}
