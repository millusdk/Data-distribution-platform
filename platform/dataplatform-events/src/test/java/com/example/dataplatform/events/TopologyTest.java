package com.example.dataplatform.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class TopologyTest {

    @Test
    void buildsConsistentNames() {
        assertThat(Topology.exchange("example")).isEqualTo("dp.example.changes");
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
    void rejectsNamesInsteadOfConvertingThem() {
        assertThatIllegalArgumentException().isThrownBy(() -> Topology.exchange("Example"));
        assertThatIllegalArgumentException().isThrownBy(() -> Topology.queue("example", "Product"));
        assertThatIllegalArgumentException().isThrownBy(() -> Topology.queue("example", " product"));
    }

    @Test
    void appliesDefaults() {
        ChangeEvent event = new ChangeEvent(null, "example", "product", "1", null, null);
        assertThat(event.eventId()).isNotBlank();
        assertThat(event.occurredAt()).isNotNull();
        assertThat(event.metadata()).isEmpty();
    }
}
