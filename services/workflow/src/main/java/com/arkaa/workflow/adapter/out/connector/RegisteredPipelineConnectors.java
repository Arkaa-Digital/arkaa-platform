package com.arkaa.workflow.adapter.out.connector;

import com.arkaa.workflow.application.PipelineConnectors;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public final class RegisteredPipelineConnectors implements PipelineConnectors {
  private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9-]{0,59}");

  public record Name(UUID tenant, String code) {
    public Name {
      Objects.requireNonNull(tenant, "tenant");
      if (code == null || !CODE.matcher(code).matches()) {
        throw new IllegalArgumentException("Invalid pipeline connector name");
      }
    }
  }

  @FunctionalInterface
  public interface Source {
    List<Map<String, Object>> read(Operation operation);
  }

  @FunctionalInterface
  public interface Lookup {
    List<Map<String, Object>> read(Operation operation, List<Map<String, Object>> input);
  }

  @FunctionalInterface
  public interface Writer {
    /** Verify the credential, audit the original actor and deduplicate by run and step. */
    void write(Operation operation, List<Map<String, Object>> input, String credential);
  }

  @FunctionalInterface
  public interface WorkerCredentials {
    /** Issue signed scope for this named write only after checking the actor's current access. */
    Optional<String> forWrite(Operation operation);
  }

  private final Map<Name, Source> sources;
  private final Map<Name, Lookup> lookups;
  private final Map<Name, Writer> writers;
  private final WorkerCredentials credentials;

  public RegisteredPipelineConnectors(
      Map<Name, Source> sources,
      Map<Name, Lookup> lookups,
      Map<Name, Writer> writers,
      WorkerCredentials credentials) {
    this.credentials = Objects.requireNonNull(credentials);
    this.sources = Map.copyOf(sources);
    this.lookups = Map.copyOf(lookups);
    this.writers = Map.copyOf(writers);
  }

  @Override
  public List<Map<String, Object>> source(Operation operation) {
    return required(sources, operation).read(operation);
  }

  @Override
  public List<Map<String, Object>> lookup(Operation operation, List<Map<String, Object>> rows) {
    return required(lookups, operation).read(operation, rows);
  }

  @Override
  public void write(Operation operation, List<Map<String, Object>> rows) {
    var writer = required(writers, operation);
    var credential =
        credentials
            .forWrite(operation)
            .filter(value -> !value.isBlank())
            .orElseThrow(() -> new SecurityException("Signed worker write scope is unavailable"));
    writer.write(operation, rows, credential);
  }

  private static <T> T required(Map<Name, T> bindings, Operation operation) {
    T binding = bindings.get(new Name(operation.scope().tenantId(), operation.connector()));
    if (binding == null) {
      throw new SecurityException("Connector operation is unavailable for the tenant");
    }
    return binding;
  }
}
