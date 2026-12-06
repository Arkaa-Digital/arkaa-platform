package com.arkaa.gateway;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class GatewayErrors implements ErrorController {
  @RequestMapping("/error")
  void error(HttpServletRequest request, HttpServletResponse response) throws IOException {
    var statusCode = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
    HttpStatus status = statusCode instanceof Integer value ? HttpStatus.resolve(value) : null;
    if (status == null || status.is5xxServerError()) {
      status = HttpStatus.BAD_GATEWAY;
    }
    GatewayFilter.problem(request, response, status, "GATEWAY-REQUEST-FAILED");
  }
}
