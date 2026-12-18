package com.example.dataplatform.contract;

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
        assertThat(Topology.refreshExchange("example")).isEqualTo("dp.example.refresh");
        assertThat(Topology.loaderEvents("example")).isEqualTo("dp.example.loader-events");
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
}
