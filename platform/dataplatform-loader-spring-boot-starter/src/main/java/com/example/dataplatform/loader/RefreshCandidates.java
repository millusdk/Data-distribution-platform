package com.example.dataplatform.loader;

import java.time.Instant;
import java.util.List;

/** Finds the stored documents that are due for a refresh. */
@FunctionalInterface
public interface RefreshCandidates {

    /**
     * The ids of at most {@code limit} documents last refreshed before {@code refreshedBefore}
     * (or never), oldest first.
     */
    List<String> oldest(Instant refreshedBefore, int limit);
}
