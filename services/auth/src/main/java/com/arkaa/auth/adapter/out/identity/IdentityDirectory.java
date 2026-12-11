package com.arkaa.auth.adapter.out.identity;

import com.arkaa.auth.application.EffectivePermissions.IdentityStatus;
import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class IdentityDirectory implements IdentityStatus {
  private final Map<UUID, URI> directories;
  private final ReadAccount upstream;

  public IdentityDirectory(Map<UUID, URI> directories, ReadAccount upstream) {
    directories.values().forEach(IdentityDirectory::validate);
    this.directories = Map.copyOf(directories);
    this.upstream = Objects.requireNonNull(upstream);
  }

  @Override
  public boolean enabled(UUID tenant, UUID user) {
    var directory = directories.get(tenant);
    if (directory == null) {
      throw new IdentityUnavailable();
    }
    var status = upstream.read(directory.resolve(user.toString()), tenant);
    return switch (status.code()) {
      case 200 -> {
        if (!user.equals(status.subject())) {
          throw new IdentityUnavailable();
        }
        yield status.enabled();
      }
      case 404 -> false;
      default -> throw new IdentityUnavailable();
    };
  }

  private static void validate(URI directory) {
    if (!"https".equals(directory.getScheme())
        || directory.getHost() == null
        || directory.getUserInfo() != null
        || directory.getQuery() != null
        || directory.getFragment() != null
        || !directory.getPath().endsWith("/")) {
      throw new IllegalArgumentException("Expected a configured HTTPS account directory");
    }
  }

  @FunctionalInterface
  public interface ReadAccount {
    Status read(URI account, UUID tenant);
  }

  public record Status(int code, UUID subject, boolean enabled) {}
}
