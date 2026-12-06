package com.arkaa.gateway;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;

@RestController
final class GatewayErrors implements ErrorController {
  @RequestMapping("/error")
  void error(HttpServletRequest request, HttpServletResponse response) throws IOException {
    var statusCode = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
    HttpStatus status = statusCode instanceof Integer value ? HttpStatus.resolve(value) : null;
    if (status == null || status == HttpStatus.INTERNAL_SERVER_ERROR) {
      status = classify(request.getAttribute(RequestDispatcher.ERROR_EXCEPTION));
    }
    GatewayFilter.problem(request, response, status, "GATEWAY-REQUEST-FAILED");
  }

  private static HttpStatus classify(Object failure) {
    if (!(failure instanceof Throwable current)) return HttpStatus.INTERNAL_SERVER_ERROR;
    boolean upstream = false;
    while (current != null) {
      if (current instanceof ResourceAccessException) upstream = true;
      if (upstream
          && (current instanceof SocketTimeoutException
              || current instanceof HttpTimeoutException)) {
        return HttpStatus.GATEWAY_TIMEOUT;
      }
      current = current.getCause();
    }
    return upstream ? HttpStatus.BAD_GATEWAY : HttpStatus.INTERNAL_SERVER_ERROR;
  }
}
