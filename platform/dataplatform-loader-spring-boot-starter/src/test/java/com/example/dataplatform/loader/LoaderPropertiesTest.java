package com.example.dataplatform.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.Test;

class LoaderPropertiesTest {

    @Test
    void namesFollowTheConvention() {
        LoaderProperties properties = new LoaderProperties("crm", "customer", "http://x/{id}", null, true, 5);

        assertThat(properties.queueName()).isEqualTo("dp.crm.customer");
        assertThat(properties.indexName()).isEqualTo("dp-crm-customer");
    }

    @Test
    void indexCanBeOverridden() {
        assertThat(new LoaderProperties("crm", "customer", null, "customers-v2", true, 5).indexName())
                .isEqualTo("customers-v2");
        assertThat(new LoaderProperties("crm", "customer", null, " ", true, 5).indexName())
                .isEqualTo("dp-crm-customer");
    }

    @Test
    void systemAndEntityTypeAreRequired() {
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties(null, "customer", null, null, true, 5))
                .withMessageContaining("dataplatform.loader.system");
        assertThatIllegalStateException().isThrownBy(() -> new LoaderProperties("crm", " ", null, null, true, 5))
                .withMessageContaining("dataplatform.loader.entity-type");
    }

    @Test
    void invalidNamesAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LoaderProperties("crm", "Customer!", null, null, true, 5));
    }
}
