package com.arkaa.workflow.application;

import com.arkaa.workflow.application.ProcessDispatch.Completed;
import com.arkaa.workflow.application.ProcessDispatch.Request;
import com.arkaa.workflow.domain.DiscountApprovalTemplate;
import com.arkaa.workflow.domain.DiscountApprovalTemplate.Route;
import com.arkaa.workflow.domain.ProcessGraph;
import com.arkaa.workflow.domain.ProcessGraph.Kind;
import com.arkaa.workflow.domain.ProcessGraph.Step;
import com.arkaa.workflow.domain.TaskOutcome.Decision;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Sample definition only. Supply stable task identifiers and a notification sink keyed by request.
 */
public record DiscountProcess(
    UUID requester,
    UUID task,
    BigDecimal percent,
    Instant started,
    Approvals approvals,
    BiConsumer<Request, Decision> notifyOutcome)
    implements ProcessDispatch.Handler {
  @FunctionalInterface
  public interface Approvals {
    Optional<Decision> openOrRead(Request request, UUID task, UUID requester, Route route);
  }

  public static ProcessGraph definition() {
    return new ProcessGraph(
        "route",
        Map.of(
            "route", new Step(Kind.CONDITION, List.of("review", "result"), null),
            "review", new Step(Kind.APPROVAL, List.of("result"), null),
            "result", new Step(Kind.NOTIFY, List.of("end"), null),
            "end", new Step(Kind.END, List.of(), null)));
  }

  @Override
  public Optional<Completed> dispatch(Request request) {
    var route = DiscountApprovalTemplate.route(percent, started);
    if (request.kind() == Kind.CONDITION) {
      return Optional.of(new Completed(route.role() != null));
    }
    if (request.kind() != Kind.APPROVAL && request.kind() != Kind.NOTIFY) {
      throw new IllegalArgumentException("Unexpected discount step");
    }
    var decision =
        route.role() == null
            ? Optional.of(Decision.APPROVE)
            : approvals.openOrRead(request, task, requester, route);
    return decision.map(result -> {
      if (request.kind() == Kind.NOTIFY) {
        notifyOutcome.accept(request, result);
      }
      return new Completed(null);
    });
  }
}
