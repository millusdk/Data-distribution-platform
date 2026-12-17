package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;

import java.util.Optional;

import com.example.dataplatform.loader.DocumentStore;
import com.example.dataplatform.loader.DocumentValidator;
import com.example.dataplatform.loader.EntityLoader;
import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.TestProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.web.client.RestClient;

/**
 * Which {@link EntityLoader} a loader uses: the HTTP loader for a {@code source-url} unless the
 * application has its own, never both.
 */
class LoaderSelectionTest {

    private final DataPlatformLoaderAutoConfiguration configuration = new DataPlatformLoaderAutoConfiguration();
    private final JsonMapper jsonMapper = JsonMapper.shared();

    @Test
    void theHttpLoaderServesASourceUrl() {
        LoaderProperties properties = properties("http://crm/{id}");
        HttpJsonEntityLoader loader = DataPlatformLoaderAutoConfiguration.httpLoader(properties, RestClient.builder(),
                ClientHttpRequestFactoryBuilder.detect(), HttpClientSettings.defaults(), null, jsonMapper);

        assertThat(configuration.changeEventProcessor(properties, loader, jsonMapper, mock(DocumentStore.class),
                DocumentValidator.NONE)).isNotNull();
    }

    @Test
    void aCustomLoaderIsUsedWithoutSourceUrl() {
        EntityLoader<?> custom = id -> Optional.empty();

        assertThat(configuration.changeEventProcessor(properties(null), custom, jsonMapper,
                mock(DocumentStore.class), DocumentValidator.NONE)).isNotNull();
    }

    @Test
    void aCustomLoaderNextToASourceUrlIsAnError() {
        EntityLoader<?> custom = id -> Optional.empty();

        assertThatIllegalStateException()
                .isThrownBy(() -> configuration.changeEventProcessor(properties("http://crm/{id}"), custom, jsonMapper,
                        mock(DocumentStore.class), DocumentValidator.NONE))
                .withMessageContaining("not both");
    }

    @Test
    void withoutSourceUrlOrCustomLoaderTheStartupNamesTheProperty() {
        assertThatIllegalStateException()
                .isThrownBy(() -> configuration.dataPlatformHttpEntityLoader(properties(null), null, null, null, null,
                        jsonMapper))
                .withMessageContaining("dataplatform.loader.source-url' must be set");
    }

    private static LoaderProperties properties(String sourceUrl) {
        return TestProperties.loader("system", "crm", "entity-type", "customer", "source-url", sourceUrl);
    }
}
