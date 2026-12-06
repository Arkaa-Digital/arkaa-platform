package com.arkaa.platform.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@PreAuthorize("T(com.arkaa.platform.security.RequestDataScope).require().hasPermission('{value}')")
public @interface RequiresPermission {
  String value();
}
