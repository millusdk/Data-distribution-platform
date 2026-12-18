package com.example.dataplatform.loader;

/**
 * Where the loader records each message it handled, for tools that show what loaders did
 * lately. Off by default ({@link #NONE}); with {@code dataplatform.loader.event-log.enabled}
 * the starter records to Elasticsearch ({@link ElasticsearchProcessedEventLog}). Like the
 * starter's other parts, it can't be replaced by a bean of the application's own.
 */
@FunctionalInterface
public interface ProcessedEventLog {

    /** Records nothing. */
    ProcessedEventLog NONE = event -> {
    };

    /**
     * Called on the listener's thread once a message is handled, whatever the outcome. Must
     * return at once and never throw: recording must not slow down or fail processing.
     */
    void record(ProcessedEvent event);
}
