package com.example.dataplatform.loader;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;

/** Builds the loader's observations, so each carries the same tags. */
final class LoaderObservations {

    private LoaderObservations() {
    }

    /**
     * A new, not yet started observation that begins its own trace (it never continues the
     * current one), tagged with the loader's system and entity type.
     *
     * @param contextualName the span name, e.g. {@code process customer}
     */
    static Observation newTrace(String name, String contextualName, LoaderProperties properties,
            ObservationRegistry registry) {
        return Observation.createNotStarted(name, registry)
                .parentObservation(null)
                .contextualName(contextualName)
                .lowCardinalityKeyValue(LoaderTags.SYSTEM, properties.system())
                .lowCardinalityKeyValue(LoaderTags.ENTITY_TYPE, properties.entityType());
    }
}
