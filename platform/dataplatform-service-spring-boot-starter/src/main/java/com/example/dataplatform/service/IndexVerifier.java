package com.example.dataplatform.service;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.mapping.Property;
import co.elastic.clients.elasticsearch._types.mapping.PropertyBase;
import co.elastic.clients.elasticsearch._types.mapping.TypeMapping;
import com.example.dataplatform.contract.DocumentMetadata;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.QueryFields.Type;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks that the indexes the service reads from exist and are mapped the way the service
 * needs. Indexes are created and changed outside the application, by the hosting provider
 * (locally by the Compose bootstrap from {@code infra/elasticsearch/indexes}), so the service
 * only verifies them.
 * <p>
 * An index is checked when the first repository for it is created
 * ({@link DocumentRepositoryFactory}); repositories are beans, so a problem stops the startup
 * with a message naming what is missing. For each index (an alias; every physical index it
 * points to is checked):
 * <ul>
 * <li>it exists;</li>
 * <li>the tie-breaker field ({@code dataplatform.service.tie-breaker-field}) is a keyword, so
 * every search can sort on it;</li>
 * <li>{@code _dp.refreshedAt} is a date, so the loader can stamp documents for the background
 * refresh even under a {@code strict} mapping;</li>
 * <li>every field the repository filters, sorts and searches on is mapped with a type its
 * queries work on ({@link Type#mappingTypes()}).</li>
 * </ul>
 * If Elasticsearch can't be reached, the check is retried with a growing delay for
 * {@code dataplatform.service.index-check-timeout} before the startup fails. A missing index or
 * field fails at once: waiting doesn't fix it.
 */
class IndexVerifier {

    private static final Logger log = LoggerFactory.getLogger(IndexVerifier.class);

    private static final Duration MAX_BACKOFF = Duration.ofSeconds(10);

    /** Mapping types a search field can have: full text, or exact strings. */
    private static final Set<String> SEARCHABLE = union(Type.TEXT.mappingTypes(), Type.STRING.mappingTypes());

    private final ElasticsearchClient client;
    private final ServiceProperties properties;
    private final Duration initialBackoff;

    /** Alias to the mapping of each physical index it points to, for the indexes checked so far. */
    private final Map<String, Map<String, TypeMapping>> mappings = new LinkedHashMap<>();

    IndexVerifier(ElasticsearchClient client, ServiceProperties properties) {
        this(client, properties, Duration.ofSeconds(1));
    }

    IndexVerifier(ElasticsearchClient client, ServiceProperties properties, Duration initialBackoff) {
        this.client = client;
        this.properties = properties;
        this.initialBackoff = initialBackoff;
    }

    /**
     * Checks that {@code alias} exists and has the platform's fields, the first time it is asked
     * for, and that every field of {@code fields} and every search field is mapped in it with a
     * type its queries work on.
     *
     * @param fields what the repository filters and sorts on; {@code null} for neither
     * @throws IllegalStateException naming every problem found
     */
    synchronized void verify(String alias, QueryFields fields, List<String> searchFields) {
        if (!mappings.containsKey(alias)) {
            verifyIndex(alias);
        }
        List<String> problems = new ArrayList<>();
        if (fields != null) {
            for (QueryFields.Field field : fields.fields()) {
                String role = "query field '" + field.name() + "' (" + field.type() + ")";
                if (field.path() != null) {
                    check(alias, field.path(), role, field.type().mappingTypes(), problems);
                }
                if (field.textPath() != null) {
                    check(alias, field.textPath(), role + ", full-text", Type.TEXT.mappingTypes(), problems);
                }
            }
        }
        for (String searchField : searchFields) {
            String path = searchField.replaceFirst("\\^.*$", "");
            if (!path.contains("*")) {
                check(alias, path, "search field '" + searchField + "'", SEARCHABLE, problems);
            }
        }
        fail(alias, problems);
    }

    private void verifyIndex(String alias) {
        Map<String, TypeMapping> indexMappings;
        try {
            indexMappings = fetch(alias);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while checking index '" + alias + "'", ex);
        }
        if (indexMappings.isEmpty()) {
            fail(alias, List.of("it doesn't exist. Indexes are created outside the service (by the hosting "
                    + "provider; locally by the elasticsearch-bootstrap container from infra/elasticsearch/indexes)"));
        }
        mappings.put(alias, indexMappings);
        List<String> problems = new ArrayList<>();
        check(alias, properties.tieBreakerField(), "the tie-breaker field (dataplatform.service.tie-breaker-field)",
                Type.ID.mappingTypes(), problems);
        check(alias, DocumentMetadata.REFRESHED_AT_PATH, "the platform's own field for the background refresh",
                Type.DATE_TIME.mappingTypes(), problems);
        if (!problems.isEmpty()) {
            mappings.remove(alias);
            fail(alias, problems);
        }
        log.info("Index {} ({}) exists and has the platform's fields", alias,
                String.join(", ", indexMappings.keySet()));
    }

    private void check(String alias, String path, String role, Set<String> allowed, List<String> problems) {
        mappings.get(alias).forEach((index, mapping) -> {
            Property property = resolve(mapping, path);
            if (property == null) {
                problems.add(role + ": '" + path + "' is not mapped in index " + index + " (" + alias + ")");
            }
            else if (!allowed.contains(property._kind().jsonValue())) {
                problems.add(role + ": '" + path + "' is mapped as " + property._kind().jsonValue() + " in index "
                        + index + " (" + alias + "), but needs one of " + allowed.stream().sorted().toList());
            }
        });
    }

    /** Follows a dotted path through object properties and multi-fields. */
    static Property resolve(TypeMapping mapping, String path) {
        Map<String, Property> properties = mapping.properties();
        Map<String, Property> fields = Map.of();
        Property property = null;
        for (String segment : path.split("\\.")) {
            property = properties.containsKey(segment) ? properties.get(segment) : fields.get(segment);
            if (property == null) {
                return null;
            }
            if (property._get() instanceof PropertyBase base) {
                properties = base.properties();
                fields = base.fields();
            }
            else {
                properties = Map.of();
                fields = Map.of();
            }
        }
        return property;
    }

    /** The mapping of each physical index of {@code alias}; empty if it doesn't exist. */
    private Map<String, TypeMapping> fetch(String alias) throws InterruptedException {
        long deadline = System.nanoTime() + properties.indexCheckTimeout().toNanos();
        Duration backoff = initialBackoff;
        for (int attempt = 1;; attempt++) {
            try {
                Map<String, TypeMapping> result = new LinkedHashMap<>();
                client.indices().getMapping(m -> m.index(alias)).mappings()
                        .forEach((index, record) -> result.put(index, record.mappings()));
                return result;
            }
            catch (ElasticsearchException ex) {
                if (ex.status() == 404) {
                    return Map.of();
                }
                if (ex.status() < 500 && ex.status() != 429) {
                    throw ex;
                }
                backoff = waitBeforeRetry(alias, attempt, ex, backoff, deadline);
            }
            catch (IOException ex) {
                backoff = waitBeforeRetry(alias, attempt, ex, backoff, deadline);
            }
        }
    }

    private static Duration waitBeforeRetry(String alias, int attempt, Exception cause, Duration backoff,
            long deadline) throws InterruptedException {
        if (System.nanoTime() + backoff.toNanos() > deadline) {
            throw new IllegalStateException("Could not check index '" + alias + "': Elasticsearch is unreachable "
                    + "after " + attempt + " attempt(s) (dataplatform.service.index-check-timeout)", cause);
        }
        log.warn("Could not check index {} (attempt {}), retrying in {}: {}", alias, attempt, backoff,
                cause.toString());
        Thread.sleep(backoff);
        Duration next = backoff.multipliedBy(2);
        return next.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : next;
    }

    private static void fail(String alias, List<String> problems) {
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Index '" + alias + "' doesn't match what the service needs:\n  - "
                    + String.join("\n  - ", problems));
        }
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> union = new HashSet<>(first);
        union.addAll(second);
        return Set.copyOf(union);
    }
}
