package com.example.dataplatform.service.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.example.dataplatform.service.DocumentPage;
import com.example.dataplatform.service.DocumentQuery;
import com.example.dataplatform.service.DocumentRepository;
import com.example.dataplatform.service.InvalidQueryException;
import com.example.dataplatform.service.Snapshot;
import com.example.dataplatform.service.SnapshotExpiredException;
import com.example.dataplatform.service.query.Filter;
import com.example.dataplatform.service.query.Sort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A service's repository against a real Elasticsearch: searches, paging by number and by
 * cursor, snapshots (points in time) and counting.
 */
@SpringBootTest(classes = ServiceTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "it.alias=" + DocumentRepositoryIT.ALIAS,
                "dataplatform.service.indexes=" + DocumentRepositoryIT.ALIAS,
                "dataplatform.service.count-limit=5" })
class DocumentRepositoryIT {

    static final String ALIAS = "dp-it-service-item";
    static final String MAPPING = """
            {
              "dynamic": "strict",
              "properties": {
                "id":       { "type": "keyword" },
                "name":     { "type": "text", "fields": { "keyword": { "type": "keyword" } } },
                "price":    { "type": "float" },
                "category": { "type": "keyword" },
                "_dp":      { "properties": { "refreshedAt": { "type": "date" } } }
              }
            }""";

    private static final ElasticsearchClient elasticsearch = Infrastructure.elasticsearch();

    @Autowired
    private DocumentRepository<Item> items;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.elasticsearch.uris", Infrastructure::uri);
    }

    /** 12 items: ids 01–12, categories alternating a/b, price 10 × id, "mug" in every third name. */
    @BeforeAll
    static void documents() throws IOException {
        Infrastructure.createIndex(elasticsearch, ALIAS, MAPPING);
        for (int i = 1; i <= 12; i++) {
            store(new Item(String.format("%02d", i), (i % 3 == 0 ? "Coffee mug " : "Notebook ") + i, 10.0 * i,
                    i % 2 == 0 ? "b" : "a"));
        }
    }

    @AfterEach
    void removeExtraItems() throws IOException {
        elasticsearch.delete(d -> d.index(ALIAS).id("00").refresh(Refresh.True));
    }

    @Test
    void findsByIdWithoutThePlatformsFields() throws IOException {
        elasticsearch.update(u -> u.index(ALIAS).id("01").doc(Map.of("_dp", Map.of("refreshedAt",
                "2026-12-17T12:00:00Z"))).refresh(Refresh.True), Map.class);

        assertThat(items.findById("01")).contains(new Item("01", "Notebook 1", 10.0, "a"));
        assertThat(items.findById("99")).isEmpty();
        assertThat(items.findAllById(List.of("02", "03", "99")).keySet()).containsExactlyInAnyOrder("02", "03");
    }

    @Test
    void filtersAndSorts() {
        DocumentPage<Item> page = items.search(new DocumentQuery(null,
                new Filter.And(List.of(new Filter.Equals("category", "b"),
                        new Filter.NumberRange("price", null, 40.0, null, null))),
                List.of(new Sort("price", false)), null, 10));

        assertThat(ids(page)).containsExactly("12", "10", "08", "06", "04");
    }

    @Test
    void searchesTextByRelevance() {
        DocumentPage<Item> page = items.search(DocumentQuery.text("mug", null, 10));

        assertThat(ids(page)).containsExactlyInAnyOrder("03", "06", "09", "12");
    }

    @Test
    void theCursorReadsEveryDocumentOnceInOrder() {
        List<String> read = new ArrayList<>();
        String after = null;
        boolean hasNext = true;
        while (hasNext) {
            DocumentPage<Item> page = items.search(new DocumentQuery(null, null, null, null, 5, null, after, null));
            read.addAll(ids(page));
            after = page.pageInfo().cursor();
            hasNext = page.pageInfo().hasNext();
        }

        assertThat(read).containsExactly("01", "02", "03", "04", "05", "06", "07", "08", "09", "10", "11", "12");
    }

    @Test
    void aSnapshotKeepsPagesStableWhileTheIndexChanges() throws IOException {
        DocumentPage<Item> first = items.search(new DocumentQuery(null, null, null, null, 5, Snapshot.open()));
        assertThat(ids(first)).containsExactly("01", "02", "03", "04", "05");

        // A document that would sort first appears between the pages
        store(new Item("00", "Notebook 0", 0.0, "a"));

        DocumentPage<Item> second = items.search(new DocumentQuery(null, null, null, null, 5,
                Snapshot.of(first.pageInfo().snapshot()), first.pageInfo().cursor(), true));
        assertThat(ids(second)).containsExactly("06", "07", "08", "09", "10");
        // The new document is not in the snapshot
        assertThat(second.pageInfo().totalElements()).isEqualTo(12);

        DocumentPage<Item> current = items.search(new DocumentQuery(null, null, null, null, 5));
        assertThat(ids(current)).startsWith("00");
    }

    @Test
    void aClosedOrUnknownSnapshotHasExpired() throws IOException {
        DocumentPage<Item> first = items.search(new DocumentQuery(null, null, null, null, 5, Snapshot.open()));
        String snapshot = first.pageInfo().snapshot();
        elasticsearch.closePointInTime(c -> c.id(snapshot));

        assertThatThrownBy(() -> items.search(new DocumentQuery(null, null, null, null, 5, Snapshot.of(snapshot))))
                .isInstanceOf(SnapshotExpiredException.class);
        assertThatThrownBy(() -> items.search(new DocumentQuery(null, null, null, null, 5, Snapshot.of("abc"))))
                .isInstanceOf(SnapshotExpiredException.class);
    }

    @Test
    void countsUpToTheLimitUnlessAnExactCountIsAsked() {
        DocumentPage<Item> estimated = items.search(new DocumentQuery(null, null, null, null, 2));
        assertThat(estimated.pageInfo().totalElements()).isEqualTo(5);
        assertThat(estimated.pageInfo().totalElementsExact()).isFalse();

        DocumentPage<Item> exact = items.search(new DocumentQuery(null, null, null, null, 2, null, null, true));
        assertThat(exact.pageInfo().totalElements()).isEqualTo(12);
        assertThat(exact.pageInfo().totalElementsExact()).isTrue();
    }

    @Test
    void aCursorFromAnotherSortIsRefused() {
        DocumentPage<Item> byPrice = items.search(new DocumentQuery(null, null,
                List.of(new Sort("price", true)), null, 2));

        // The price cursor holds a number and an id; a name sort expects a string first
        assertThatThrownBy(() -> items.search(new DocumentQuery(null, null, List.of(new Sort("category", true),
                new Sort("price", true), new Sort("name.keyword", true)), null, 2, null,
                byPrice.pageInfo().cursor(), null)))
                .isInstanceOf(InvalidQueryException.class);
    }

    private static void store(Item item) throws IOException {
        elasticsearch.index(i -> i.index(ALIAS).id(item.id()).document(item).refresh(Refresh.True));
    }

    private static List<String> ids(DocumentPage<Item> page) {
        return page.items().stream().map(Item::id).toList();
    }
}
