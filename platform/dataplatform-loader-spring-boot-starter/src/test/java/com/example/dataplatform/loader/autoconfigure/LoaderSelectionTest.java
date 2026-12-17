package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.TestProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Which {@link EntityLoader} a loader uses: the HTTP loader for a {@code source-url} unless the
 * application has its own. That both are configured is refused by {@link LoaderSetupCheck}.
 */
class LoaderSelectionTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(HttpSourceConfiguration.class)
            .withBean(JsonMapper.class, JsonMapper::shared);

    @Test
    void theHttpLoaderServesASourceUrl() {
        runner.withBean(LoaderProperties.class, () -> properties("http://crm/{id}"))
                .run(context -> assertThat(context).getBean(EntityLoader.class)
                        .isInstanceOf(HttpJsonEntityLoader.class));
    }

    @Test
    void anEntityLoaderOfTheApplicationReplacesTheHttpLoader() {
        EntityLoader<?> custom = id -> Optional.empty();

        runner.withBean(LoaderProperties.class, () -> properties(null))
                .withBean("customLoader", EntityLoader.class, () -> custom)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(HttpJsonEntityLoader.class);
                    assertThat(context.getBean(EntityLoader.class)).isSameAs(custom);
                });
    }

    @Test
    void withoutSourceUrlOrEntityLoaderTheStartupNamesTheProperty() {
        runner.withBean(LoaderProperties.class, () -> properties(null))
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("dataplatform.loader.source-url' must be set"));
    }

    private static LoaderProperties properties(String sourceUrl) {
        return TestProperties.loader("system", "crm", "entity-type", "customer", "source-url", sourceUrl);
    }
}
