package com.arkaa.workflow.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.workflow.application.PipelineAdministration;
import com.arkaa.workflow.application.PipelineRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class PipelineListEndpointTest {
  private static final Instant CHANGED = Instant.parse("2026-12-24T08:00:00Z");
  private final List<String> afters = new ArrayList<>();
  private final List<Integer> limits = new ArrayList<>();

  private PipelineController controller(List<PipelineRepository.Summary> stored) {
    PipelineRepository repository =
        new PipelineRepository() {
          @Override
          public int upload(String code, String definition, String requestKey) {
            throw new UnsupportedOperationException();
          }

          @Override
          public Optional<String> find(String code, int number) {
            return Optional.empty();
          }

          @Override
          public boolean publish(String code, int number) {
            return false;
          }

          @Override
          public List<Summary> list(String after, int limit) {
            afters.add(after);
            limits.add(limit);
            return stored.stream()
                .filter(row -> row.code().compareTo(after) > 0)
                .limit(limit)
                .toList();
          }
        };
    return new PipelineController(new PipelineAdministration(repository, (t, c, k) -> false));
  }

  private static PipelineRepository.Summary row(String code, Integer published) {
    return new PipelineRepository.Summary(code, 3, published, CHANGED);
  }

  @Test
  void listsPipelinesWithoutDefinitionsAndOmitsAnUnpublishedVersion() {
    var page = controller(List.of(row("admissions", 2), row("discharge", null))).list(null, 50);

    assertEquals(
        List.of(
            Map.of(
                "code",
                "admissions",
                "latestVersion",
                3,
                "publishedVersion",
                2,
                "updatedAt",
                "2026-12-24T08:00:00Z"),
            Map.of("code", "discharge", "latestVersion", 3, "updatedAt", "2026-12-24T08:00:00Z")),
        page.get("items"));
    assertFalse(page.containsKey("nextCursor"));
    assertEquals(List.of(""), afters);
    assertEquals(List.of(51), limits);
  }

  @Test
  void pagesInCodeOrderWithAnOpaqueCursor() {
    var stored = List.of(row("a-one", 1), row("b-two", 1), row("c-three", null));
    var endpoint = controller(stored);

    var first = endpoint.list(null, 2);
    String cursor = (String) first.get("nextCursor");
    assertEquals(
        "b-two", new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8));
    var second = endpoint.list(cursor, 2);

    assertEquals(2, ((List<?>) first.get("items")).size());
    assertEquals(List.of("c-three"), codes(second));
    assertFalse(second.containsKey("nextCursor"));
    assertEquals("b-two", afters.getLast());
  }

  @Test
  void refusesAnInvalidPageSizeOrCursorWithoutReadingTheStore() {
    var endpoint = controller(List.of(row("a-one", 1)));
    String notACode =
        Base64.getUrlEncoder().encodeToString("x' OR 1=1".getBytes(StandardCharsets.UTF_8));

    for (int limit : new int[] {0, 101}) {
      var refused = assertThrows(ResponseStatusException.class, () -> endpoint.list(null, limit));
      assertEquals(HttpStatus.BAD_REQUEST, refused.getStatusCode());
    }
    for (String cursor : List.of("%%%", notACode, "a".repeat(129))) {
      var refused = assertThrows(ResponseStatusException.class, () -> endpoint.list(cursor, 10));
      assertEquals(HttpStatus.BAD_REQUEST, refused.getStatusCode());
    }
    assertEquals(List.of(), afters);
  }

  @SuppressWarnings("unchecked")
  private static List<String> codes(Map<String, Object> page) {
    return ((List<Map<String, Object>>) page.get("items"))
        .stream().map(item -> (String) item.get("code")).toList();
  }
}
