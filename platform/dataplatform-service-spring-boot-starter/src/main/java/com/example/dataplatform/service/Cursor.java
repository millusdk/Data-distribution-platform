package com.example.dataplatform.service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import co.elastic.clients.elasticsearch._types.FieldValue;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The position of a result in a sorted search: the sort values of that result, as Elasticsearch
 * returns them, encoded as an opaque, URL-safe string. Passed back as {@code search_after}, it
 * continues the search right after that result, however deep.
 * <p>
 * The values are kept with their type ({@code l} whole number, {@code d} decimal, {@code s}
 * string, {@code b} boolean, {@code n} missing), since Elasticsearch needs them as it returned
 * them. A cursor only describes a position; whether it fits the search it is used with is
 * checked by Elasticsearch.
 */
final class Cursor {

    /** Far more than the sort values of any allowed sort need. */
    static final int MAX_LENGTH = 4096;

    private static final JsonMapper JSON = JsonMapper.shared();

    private Cursor() {
    }

    static String encode(List<FieldValue> values) {
        ArrayNode array = JSON.createArrayNode();
        for (FieldValue value : values) {
            ObjectNode entry = array.addObject();
            switch (value._kind()) {
                case Long -> entry.put("l", value.longValue());
                case Double -> entry.put("d", value.doubleValue());
                case String -> entry.put("s", value.stringValue());
                case Boolean -> entry.put("b", value.booleanValue());
                case Null -> entry.putNull("n");
                default -> throw new IllegalStateException("Unexpected sort value " + value);
            }
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(array));
    }

    /** @throws IllegalArgumentException when {@code cursor} is not one this class wrote */
    static List<FieldValue> decode(String cursor) {
        if (cursor == null || cursor.isBlank() || cursor.length() > MAX_LENGTH) {
            throw invalid();
        }
        try {
            JsonNode array = JSON.readTree(Base64.getUrlDecoder().decode(cursor));
            if (!array.isArray() || array.isEmpty()) {
                throw invalid();
            }
            List<FieldValue> values = new ArrayList<>();
            for (JsonNode entry : array) {
                values.add(value(entry));
            }
            return values;
        }
        catch (IllegalArgumentException | JacksonException ex) {
            throw invalid();
        }
    }

    private static FieldValue value(JsonNode entry) {
        if (!entry.isObject() || entry.size() != 1) {
            throw invalid();
        }
        JsonNode value;
        if ((value = entry.get("l")) != null && value.isIntegralNumber()) {
            return FieldValue.of(value.longValue());
        }
        if ((value = entry.get("d")) != null && value.isNumber()) {
            return FieldValue.of(value.doubleValue());
        }
        if ((value = entry.get("s")) != null && value.isString()) {
            return FieldValue.of(value.stringValue());
        }
        if ((value = entry.get("b")) != null && value.isBoolean()) {
            return FieldValue.of(value.booleanValue());
        }
        if ((value = entry.get("n")) != null && value.isNull()) {
            return FieldValue.NULL;
        }
        throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("cursor is not valid: pass the cursor of a previous page unchanged");
    }
}
