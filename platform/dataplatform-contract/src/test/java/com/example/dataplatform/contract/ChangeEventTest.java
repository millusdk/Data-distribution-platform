package com.example.dataplatform.contract;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ChangeEventTest {

    @Test
    void appliesDefaults() {
        ChangeEvent event = new ChangeEvent(null, "example", "product", "1", null, null);
        assertThat(event.eventId()).isNotBlank();
        assertThat(event.occurredAt()).isNotNull();
        assertThat(event.metadata()).isEmpty();
    }
}
