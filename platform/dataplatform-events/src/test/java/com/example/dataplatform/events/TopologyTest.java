package com.example.dataplatform.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class TopologyTest {

    @Test
    void buildsConsistentNames() {
        assertThat(Topology.exchange("Example")).isEqualTo("dp.example.changes");
        assertThat(Topology.queue("example", "product")).isEqualTo("dp.example.product");
        assertThat(Topology.deadLetterQueue("example", "product")).isEqualTo("dp.example.product.dlq");
        assertThat(Topology.index("example", "product")).isEqualTo("dp-example-product");
    }

    @Test
    void rejectsNamesThatWouldBreakRoutingOrIndexNames() {
        assertThatIllegalArgumentException().isThrownBy(() -> Topology.queue("example", "my.product"));
        assertThatIllegalArgumentException().isThrownBy(() -> Topology.index("ex ample", "product"));
    }

    @Test
    void appliesDefaults() {
        ChangeEvent event = new ChangeEvent(null, "example", "product", "1", null, null, null);
        assertThat(event.eventId()).isNotBlank();
        assertThat(event.changeType()).isEqualTo(ChangeType.UPSERT);
        assertThat(event.occurredAt()).isNotNull();
        assertThat(event.metadata()).isEmpty();
    }
}
