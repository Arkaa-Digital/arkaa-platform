package com.arkaa.order.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.order.application.OrderRepository.OrderableItem;
import com.arkaa.order.application.OrderRepository.ServiceOrder;
import com.arkaa.order.domain.OrderInput;
import com.arkaa.order.domain.OrderableItemInput;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.persistence.PersistenceContext;
import java.net.URI;
import java.time.Clock;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orderable items and the service order envelope (CORE-020). Orders are placed only against an open
 * encounter of the current facility and only for active items; only a placed order can be
 * cancelled, with a reason.
 */
@Service
@Transactional(readOnly = true)
public class Orders {
  /** The request breaks a rule; the code names it. */
  public static final class Refused extends RuntimeException {
    private final String code;

    public Refused(String code, String message) {
      super(message);
      this.code = code;
    }

    public String code() {
      return code;
    }
  }

  /** The record changed or is final, or the key or code is already used. */
  public static final class Conflict extends RuntimeException {
    public Conflict(String message) {
      super(message);
    }
  }

  private static final String TRACE = "00-(?!0{32}-)[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}";
  private final OrderRepository records;
  private final EventPublisher events;
  private final Clock clock;
  private final UuidV7 ids;
  private final AccessAudit audit;

  Orders(OrderRepository records, EventPublisher events, Clock clock, AccessAudit audit) {
    this.records = records;
    this.events = events;
    this.clock = clock;
    this.ids = new UuidV7(clock);
    this.audit = audit;
  }

  /** Reads of orders are audited, so they run in a writable transaction. */
  @Transactional
  public Optional<ServiceOrder> read(UUID tenant, UUID facility, UUID id, String trace) {
    var found = find(tenant, facility, id);
    found.ifPresent(o -> audit.record("VIEW", subject(o, trace), Map.of(), Map.of(), "read"));
    return found;
  }

  private AccessAudit.Subject subject(ServiceOrder o, String trace) {
    return new AccessAudit.Subject(
        "SERVICE_ORDER", o.id(), o.facilityId(), o.patientId(), traceId(trace));
  }

  private String traceId(String trace) {
    return trace != null && trace.matches(TRACE)
        ? trace.substring(3, 35)
        : ids.generate().toString().replace("-", "");
  }

  public Optional<OrderableItem> item(UUID tenant, UUID id) {
    return records.findItem(tenant, id);
  }

  @Transactional
  public OrderableItem addItem(
      UUID tenant, UUID facility, UUID actor, OrderableItemInput input, String trace) {
    var item =
        records
            .insertItem(tenant, actor, ids.generate(), input)
            .orElseThrow(() -> new Conflict("The item code is already used"));
    audit.record(
        "CREATE",
        new AccessAudit.Subject("ORDERABLE_ITEM", item.id(), facility, null, traceId(trace)),
        Map.of(),
        Map.of("code", input.code(), "category", input.category().name()),
        "catalogue");
    return item;
  }

  public Optional<ServiceOrder> find(UUID tenant, UUID facility, UUID id) {
    return records.find(tenant, id).filter(o -> o.facilityId().equals(facility));
  }

  @Transactional
  public ServiceOrder place(
      UUID tenant, UUID facility, UUID actor, UUID request, OrderInput input, String trace) {
    var replay = records.findByRequest(tenant, request);
    if (replay.isPresent()) return sameOrder(replay.get(), facility, input);
    var encounter =
        records
            .encounter(tenant, input.encounterId())
            .filter(e -> e.facilityId().equals(facility))
            .orElseThrow(
                () -> new Refused("ORD-ENCOUNTER-UNKNOWN", "The encounter is not known here"));
    if (!encounter.open()) {
      throw new Refused("ORD-ENCOUNTER-FINISHED", "Orders need an open encounter");
    }
    if (records.activeItems(tenant, input.orderableItemIds()) != input.orderableItemIds().size()) {
      throw new Refused("ORD-ITEM-INACTIVE", "Every item must be an active orderable item");
    }
    var created =
        records.insert(
            tenant,
            facility,
            actor,
            ids.generate(),
            request,
            encounter.patientId(),
            input,
            clock.instant());
    if (created.isPresent()) {
      var order = created.get();
      publish(order, "ord.order.placed.v1", trace);
      audit.record("CREATE", subject(order, trace), Map.of(), Map.of("status", "PLACED"), "place");
      return order;
    }
    return sameOrder(records.findByRequest(tenant, request).orElseThrow(), facility, input);
  }

  private static ServiceOrder sameOrder(ServiceOrder prior, UUID facility, OrderInput input) {
    if (!same(prior.details(), input) || !prior.facilityId().equals(facility)) {
      throw new Conflict("The request key belongs to another order");
    }
    return prior;
  }

  @Transactional
  public Optional<ServiceOrder> cancel(
      UUID tenant, UUID facility, UUID actor, UUID id, long version, String reason, String trace) {
    if (reason == null || reason.isBlank() || reason.length() > 300) {
      throw new Refused("ORD-REASON-REQUIRED", "A reason of up to 300 characters is required");
    }
    var current = find(tenant, facility, id);
    if (current.isEmpty()) return Optional.empty();
    if (!"PLACED".equals(current.get().status())) {
      throw new Conflict("Only a placed order can be cancelled");
    }
    var cancelled =
        records
            .cancel(tenant, actor, id, version, reason.strip(), clock.instant())
            .orElseThrow(() -> new Conflict("The order changed; reload it"));
    publish(cancelled, "ord.order.cancelled.v1", trace);
    audit.record(
        "UPDATE",
        subject(cancelled, trace),
        Map.of("status", "PLACED"),
        Map.of("status", cancelled.status()),
        "cancel");
    return Optional.of(cancelled);
  }

  private static boolean same(OrderInput a, OrderInput b) {
    return a.encounterId().equals(b.encounterId())
        && a.priority() == b.priority()
        && new HashSet<>(a.orderableItemIds()).equals(new HashSet<>(b.orderableItemIds()))
        && java.util.Objects.equals(a.clinicalNote(), b.clinicalNote());
  }

  private void publish(ServiceOrder order, String type, String trace) {
    var scope = PersistenceContext.require();
    String traceId = traceId(trace);
    events.publish(
        new EventEnvelope(
            ids.generate(),
            URI.create("/order"),
            type,
            clock.instant(),
            scope.tenant().tenantId(),
            order.facilityId(),
            scope.actorId(),
            traceId,
            order.id().toString(),
            Map.of(
                "orderId", order.id(),
                "encounterId", order.details().encounterId(),
                "patientId", order.patientId(),
                "priority", order.details().priority().name(),
                "orderableItemIds", order.details().orderableItemIds(),
                "status", order.status())));
  }
}
