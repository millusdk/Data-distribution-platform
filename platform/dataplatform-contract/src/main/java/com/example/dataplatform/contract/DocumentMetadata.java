package com.example.dataplatform.contract;

/**
 * Fields the platform keeps in every stored document, next to the source's data. They live
 * under one object, {@value #FIELD}, which every index definition maps (the service checks it
 * on startup). The service starter leaves it out of everything it reads, so clients never see
 * it. Source data must not use a top-level field with that name: the loader overwrites it.
 */
public final class DocumentMetadata {

    /** The object holding the platform's fields. */
    public static final String FIELD = "_dp";

    /** When the loader last fetched the document from its source and stored it (a date). */
    public static final String REFRESHED_AT = "refreshedAt";

    /** Full path of {@link #REFRESHED_AT}, for queries and sorting. */
    public static final String REFRESHED_AT_PATH = FIELD + "." + REFRESHED_AT;

    private DocumentMetadata() {
    }
}
