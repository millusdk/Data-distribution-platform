package com.example.dataplatform.service;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.validation.Validation;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.validation.ValidationBindHandler;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

/**
 * Binds {@link ServiceProperties} the way the application does, so tests get the same defaults and the
 * same validation, without repeating them.
 */
public final class TestProperties {

    private static final String PREFIX = "dataplatform.service";

    private static final SpringValidatorAdapter VALIDATOR =
            new SpringValidatorAdapter(Validation.buildDefaultValidatorFactory().getValidator());

    private TestProperties() {
    }

    /**
     * @param keyValues property names below {@code dataplatform.service} and their values, in pairs,
     *                  e.g. {@code "retry.max-retries", "3"}; a
     *                  {@code null} value leaves the property out
     * @throws BindException if a value is missing or invalid, as on startup
     */
    public static ServiceProperties service(String... keyValues) {
        Map<String, String> properties = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                properties.put(PREFIX + "." + keyValues[i], keyValues[i + 1]);
            }
        }
        return new Binder(new MapConfigurationPropertySource(properties))
                .bindOrCreate(PREFIX, Bindable.of(ServiceProperties.class), new ValidationBindHandler(VALIDATOR));
    }

    /** Why binding {@code keyValues} fails: the messages of the exception and all its causes. */
    public static String rejection(String... keyValues) {
        try {
            service(keyValues);
        }
        catch (BindException ex) {
            StringBuilder messages = new StringBuilder();
            for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
                messages.append(cause.getMessage()).append('\n');
            }
            return messages.toString();
        }
        throw new AssertionError("Expected the properties to be rejected");
    }
}
