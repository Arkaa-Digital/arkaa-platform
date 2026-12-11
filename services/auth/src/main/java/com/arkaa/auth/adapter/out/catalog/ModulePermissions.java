package com.arkaa.auth.adapter.out.catalog;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.dataformat.yaml.YAMLMapper;

public final class ModulePermissions {
  private static final YAMLMapper MANIFEST = new YAMLMapper();
  private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]*");
  private static final Pattern PERMISSION =
      Pattern.compile("[A-Z][A-Z0-9_]*(\\.[A-Z][A-Z0-9_]*){2}");

  private ModulePermissions() {}

  public static Set<String> read(String declaration) {
    var manifest = MANIFEST.readTree(declaration);
    var module = manifest.path("code").asString("");
    var entries = manifest.path("permissions");
    if (!CODE.matcher(module).matches() || !entries.isArray()) {
      throw new IllegalArgumentException("Expected a module code and permission list");
    }
    var permissions = new HashSet<String>();
    for (var entry : entries) {
      var permission = entry.asString("");
      if (!entry.isString()
          || permission.length() > 120
          || !PERMISSION.matcher(permission).matches()
          || !permission.startsWith(module + ".")
          || module.equals("SA")) {
        throw new IllegalArgumentException("Invalid tenant permission declaration");
      }
      permissions.add(permission);
    }
    return Set.copyOf(permissions);
  }
}
