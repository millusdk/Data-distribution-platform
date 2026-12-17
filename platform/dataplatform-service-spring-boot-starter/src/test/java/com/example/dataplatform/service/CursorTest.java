package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import co.elastic.clients.elasticsearch._types.FieldValue;
import org.junit.jupiter.api.Test;

class CursorTest {

    @Test
    void sortValuesSurviveTheRoundTripWithTheirType() {
        List<FieldValue> values = List.of(FieldValue.of(1797415200000L), FieldValue.of(12.5), FieldValue.of("id-7"),
                FieldValue.of(true), FieldValue.NULL);

        String cursor = Cursor.encode(values);

        assertThat(cursor).matches("[A-Za-z0-9_-]+");
        assertThat(describe(Cursor.decode(cursor))).isEqualTo(describe(values));
    }

    @Test
    void anythingElseIsRefused() {
        for (String cursor : List.of("", " ", "%%%", "x".repeat(Cursor.MAX_LENGTH + 1), encoded("{}"),
                encoded("[]"), encoded("[{\"x\":1}]"), encoded("[{\"l\":\"text\"}]"), encoded("[{\"l\":1,\"s\":\"a\"}]"))) {
            assertThatIllegalArgumentException().isThrownBy(() -> Cursor.decode(cursor))
                    .withMessageContaining("cursor is not valid");
        }
    }

    private static List<String> describe(List<FieldValue> values) {
        return values.stream().map(v -> v._kind() + ":" + v._get()).toList();
    }

    private static String encoded(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
