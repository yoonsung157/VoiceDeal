package com.voicedeal.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Skips the test class unless TEST_DB_URL is set. JUnit's own condition annotations are not @Inherited,
 * so putting @EnabledIfEnvironmentVariable on a base class does not skip its subclasses; this one is.
 */
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
public @interface RequiresTestDatabase {
}
