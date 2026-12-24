package com.arkaa.order.adapter.in.web;

import com.arkaa.order.application.OrderRepository.OrderableItem;
import com.arkaa.order.application.OrderRepository.ServiceOrder;
import com.arkaa.order.application.Orders;
import com.arkaa.order.domain.OrderInput;
import com.arkaa.order.domain.OrderableItemInput;
import com.arkaa.platform.security.RequestDataScope;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Orderable items and service orders (contracts/openapi.yaml). */
@RestController
public class OrderController {
  static final String VIEW = "ORD.ORDER.VIEW";
  static final String PLACE = "ORD.ORDER.PLACE";
  static final String CATALOGUE = "ORD.ITEM.MANAGE";
  private final Orders orders;

  OrderController(Orders orders) {
    this.orders = orders;
  }

  @PostMapping("/api/v1/orderable-items")
  ResponseEntity<ItemView> addItem(
      @RequestHeader(value = "traceparent", required = false) String trace,
      @RequestBody OrderableItemInput input) {
    var scope = RequestDataScope.require();
    if (scope.permissions().get(CATALOGUE) != RequestDataScope.Scope.TENANT) {
      throw new AccessDeniedException("Catalogue permission required");
    }
    var item =
        orders.addItem(
            scope.tenant().tenantId(),
            scope.facility().facilityId(),
            scope.actorId(),
            input,
            trace);
    return ResponseEntity.created(URI.create("/api/v1/orderable-items/" + item.id()))
        .cacheControl(CacheControl.noStore())
        .body(ItemView.from(item));
  }

  @GetMapping("/api/v1/orderable-items/{id}")
  ResponseEntity<ItemView> item(@PathVariable UUID id) {
    var scope = require(VIEW);
    return orders
        .item(scope.tenant().tenantId(), id)
        .map(i -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ItemView.from(i)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @PostMapping("/api/v1/service-orders")
  ResponseEntity<OrderView> place(
      @RequestHeader("Idempotency-Key") UUID request,
      @RequestHeader(value = "traceparent", required = false) String trace,
      @RequestBody OrderInput input) {
    var scope = require(PLACE);
    var order =
        orders.place(
            scope.tenant().tenantId(),
            scope.facility().facilityId(),
            scope.actorId(),
            request,
            input,
            trace);
    return ResponseEntity.created(URI.create("/api/v1/service-orders/" + order.id()))
        .cacheControl(CacheControl.noStore())
        .eTag(tag(order.version()))
        .body(OrderView.from(order));
  }

  @GetMapping("/api/v1/service-orders/{id}")
  ResponseEntity<OrderView> order(
      @PathVariable UUID id, @RequestHeader(value = "traceparent", required = false) String trace) {
    var scope = require(VIEW);
    return orders
        .read(scope.tenant().tenantId(), scope.facility().facilityId(), id, trace)
        .map(o -> view(o))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  record Cancel(String reason) {}

  @PostMapping("/api/v1/service-orders/{id}/cancel")
  ResponseEntity<OrderView> cancel(
      @PathVariable UUID id,
      @RequestHeader("If-Match") String match,
      @RequestHeader(value = "traceparent", required = false) String trace,
      @RequestBody Cancel body) {
    var scope = require(PLACE);
    return orders
        .cancel(
            scope.tenant().tenantId(),
            scope.facility().facilityId(),
            scope.actorId(),
            id,
            version(match),
            body == null ? null : body.reason(),
            trace)
        .map(o -> view(o))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @ExceptionHandler(Orders.Refused.class)
  ProblemDetail refused(Orders.Refused refused) {
    var problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, refused.getMessage());
    problem.setProperty("code", refused.code());
    return problem;
  }

  @ExceptionHandler({Orders.Conflict.class, DataIntegrityViolationException.class})
  ProblemDetail conflict() {
    var problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.CONFLICT, "The request conflicts with the current record");
    problem.setProperty("code", "ORD-CONFLICT");
    return problem;
  }

  /** Orders are facility records: facility or tenant scope only. */
  private static RequestDataScope require(String permission) {
    var scope = RequestDataScope.require();
    var granted = scope.permissions().get(permission);
    if (granted != RequestDataScope.Scope.FACILITY && granted != RequestDataScope.Scope.TENANT) {
      throw new AccessDeniedException("Order permission required");
    }
    return scope;
  }

  static long version(String match) {
    if (match == null || !match.matches("\"[0-9]{1,18}\"")) {
      throw new Orders.Refused("ORD-VERSION-INVALID", "Send the version from the ETag");
    }
    return Long.parseLong(match.substring(1, match.length() - 1));
  }

  private static String tag(long version) {
    return "\"" + version + "\"";
  }

  private static ResponseEntity<OrderView> view(ServiceOrder order) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .eTag(tag(order.version()))
        .body(OrderView.from(order));
  }

  record ItemView(
      UUID id, String code, String name, OrderableItemInput.Category category, boolean active) {
    static ItemView from(OrderableItem item) {
      var d = item.details();
      return new ItemView(item.id(), d.code(), d.name(), d.category(), item.active());
    }
  }

  record OrderView(
      UUID id,
      UUID encounterId,
      UUID patientId,
      OrderInput.Priority priority,
      List<UUID> orderableItemIds,
      String clinicalNote,
      String status,
      Instant placedAt,
      String cancelReason,
      long version) {
    static OrderView from(ServiceOrder o) {
      var d = o.details();
      return new OrderView(
          o.id(),
          d.encounterId(),
          o.patientId(),
          d.priority(),
          d.orderableItemIds(),
          d.clinicalNote(),
          o.status(),
          o.placedAt(),
          o.cancelReason(),
          o.version());
    }
  }
}
