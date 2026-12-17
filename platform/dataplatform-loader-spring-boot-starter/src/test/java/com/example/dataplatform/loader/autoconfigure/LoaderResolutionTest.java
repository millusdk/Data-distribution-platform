package com.example.dataplatform.loader.autoconfigure;

import static com.example.dataplatform.loader.autoconfigure.DataPlatformLoaderAutoConfiguration.resolveLoader;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.List;
import java.util.Optional;

import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.TestProperties;
import org.junit.jupiter.api.Test;

class LoaderResolutionTest {

    private final EntityLoader<?> httpLoader = id -> Optional.empty();
    private final EntityLoader<?> customLoader = id -> Optional.empty();

    private static LoaderProperties properties(String sourceUrl) {
        return TestProperties.loader("system", "crm", "entity-type", "customer", "source-url", sourceUrl);
    }

    @Test
    void sourceUrlCreatesHttpLoader() {
        assertThat(resolveLoader(properties("http://crm/{id}"), List.of(), () -> httpLoader)).isSameAs(httpLoader);
    }

    @Test
    void customBeanIsUsedWithoutSourceUrl() {
        assertThat(resolveLoader(properties(null), List.of(customLoader), () -> httpLoader)).isSameAs(customLoader);
    }

    @Test
    void neitherIsAnError() {
        assertThatIllegalStateException().isThrownBy(() -> resolveLoader(properties(null), List.of(), () -> httpLoader))
                .withMessageContaining("source-url");
    }

    @Test
    void bothIsAnError() {
        assertThatIllegalStateException()
                .isThrownBy(() -> resolveLoader(properties("http://crm/{id}"), List.of(customLoader), () -> httpLoader))
                .withMessageContaining("not both");
    }

    @Test
    void moreThanOneBeanIsAnError() {
        assertThatIllegalStateException()
                .isThrownBy(() -> resolveLoader(properties(null), List.of(customLoader, httpLoader), () -> httpLoader))
                .withMessageContaining("one entity type");
    }
}
