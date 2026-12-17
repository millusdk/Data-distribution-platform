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
import com.example.dataplatform.events.DocumentMetadata;
import com.example.dataplatform.service.query.QueryFields;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.InitializingBean;

/**
 * Checks on startup that the indexes the service reads from exist and are mapped the way the
 * service needs. Indexes are created and changed outside the application, by the hosting
 * provider (locally by the Compose bootstrap from {@code infra/elasticsearch/indexes}), so the
 * service only verifies them and fails its startup with a message naming what is missing.
 * <p>
 * For every index of {@code dataplatform.service.indexes} (an alias; every physical index it
 * points to is checked):
 * <ul>
 * <li>it exists;</li>
 * <li>the tie-breaker field ({@code dataplatform.service.tie-breaker-field}) is a keyword, so
 * every search can sort on it;</li>
 * <li>{@code _dp.refreshedAt} is a date, so the loader can stamp documents for the background
 * refresh even under a {@code strict} mapping.</li>
 * </ul>
 * When a repository is created ({@link DocumentRepositoryFactory}), the fields it filters,
 * sorts and searches on are checked against the same mappings.
 * <p>
 * If Elasticsearch can't be reached, the check is retried with a growing delay for
 * {@code dataplatform.service.index-check-timeout} before the startup fails. A missing index or
 * field fails at once: waiting doesn't fix it.
 */
public class IndexVerifier implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(IndexVerifier.class);

    private static final Duration MAX_BACKOFF = Duration.ofSeconds(10);

    private static final Set<String> KEYWORD = Set.of("keyword", "constant_keyword", "wildcard");
    private static final Set<String> TEXT = Set.of("text", "match_only_text", "search_as_you_type");
    private static final Set<String> INTEGER = Set.of("long", "integer", "short", "byte", "unsigned_long");
    private static final Set<String> NUMBER = union(INTEGER, Set.of("double", "float", "half_float", "scaled_float"));
    private static final Set<String> DATE = Set.of("date", "date_nanos");
    private static final Set<String> BOOLEAN = Set.of("boolean");
    private static final Set<String> SEARCHABLE = union(TEXT, KEYWORD);

    private final ElasticsearchClient client;
    private final ServiceProperties properties;
    private final Duration initialBackoff;

    /** Alias to the mapping of each physical index it points to. */
    private final Map<String, Map<String, TypeMapping>> mappings = new LinkedHashMap<>();

    public IndexVerifier(ElasticsearchClient client, ServiceProperties properties) {
        this(client, properties, Duration.ofSeconds(1));
    }

    IndexVerifier(ElasticsearchClient client, ServiceProperties properties, Duration initialBackoff) {
        this.client = client;
        this.properties = properties;
        this.initialBackoff = initialBackoff;
    }

    @Override
    public void afterPropertiesSet() throws InterruptedException {
        List<String> problems = new ArrayList<>();
        for (String alias : properties.indexes()) {
            Map<String, TypeMapping> indexMappings = fetch(alias);
            if (indexMappings.isEmpty()) {
                problems.add("index '" + alias + "' doesn't exist. Indexes are created outside the service "
                        + "(by the hosting provider; locally by the elasticsearch-bootstrap container from "
                        + "infra/elasticsearch/indexes)");
                continue;
            }
            mappings.put(alias, indexMappings);
            check(alias, properties.tieBreakerField(), "the tie-breaker field (dataplatform.service."
                    + "tie-breaker-field)", KEYWORD, problems);
            check(alias, DocumentMetadata.REFRESHED_AT_PATH, "the platform's own field for the background refresh",
                    DATE, problems);
        }
        fail(problems);
        mappings.forEach((alias, indexMappings) -> log.info("Index {} ({}) is mapped as the service needs", alias,
                String.join(", ", indexMappings.keySet())));
    }

    /**
     * Checks that every field of {@code fields} and every search field is mapped in
     * {@code alias} with a type its queries work on.
     *
     * @throws IllegalStateException naming every field that isn't
     */
    void verifyFields(String alias, QueryFields fields, List<String> searchFields) {
        if (!mappings.containsKey(alias)) {
            throw new IllegalStateException("Index '" + alias + "' was not checked on startup");
        }
        List<String> problems = new ArrayList<>();
        if (fields != null) {
            for (QueryFields.Field field : fields.fields()) {
                String role = "query field '" + field.name() + "' (" + field.type() + ")";
                if (field.path() != null) {
                    check(alias, field.path(), role, exactTypes(field.type()), problems);
                }
                if (field.textPath() != null) {
                    check(alias, field.textPath(), role + ", full-text", TEXT, problems);
                }
            }
        }
        for (String searchField : searchFields) {
            String path = searchField.replaceFirst("\\^.*$", "");
            if (!path.contains("*")) {
                check(alias, path, "search field '" + searchField + "'", SEARCHABLE, problems);
            }
        }
        fail(problems);
    }

    private static Set<String> exactTypes(QueryFields.Type type) {
        return switch (type) {
            case ID, STRING -> KEYWORD;
            case TEXT -> TEXT;
            case NUMBER -> NUMBER;
            case INTEGER -> INTEGER;
            case DATE_TIME -> DATE;
            case BOOLEAN -> BOOLEAN;
        };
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

    private static void fail(List<String> problems) {
        if (!problems.isEmpty()) {
            throw new IllegalStateException("The service's indexes don't match what it needs:\n  - "
                    + String.join("\n  - ", problems));
        }
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> union = new HashSet<>(first);
        union.addAll(second);
        return Set.copyOf(union);
    }
}
