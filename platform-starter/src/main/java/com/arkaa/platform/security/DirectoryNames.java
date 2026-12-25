package com.arkaa.platform.security;

import java.util.UUID;

public interface DirectoryNames {
  String displayName(UUID tenant, UUID user);
}
