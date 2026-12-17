package com.example.dataplatform.service.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;

import com.example.dataplatform.service.query.QueryFields;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.io.Resource;
import org.springframework.graphql.execution.GraphQlSource;

class QuerySchemaConfigurationTest {

    @Test
    void addsGeneratedTypesForEveryQueryFieldsBeanWithATypeName() throws Exception {
        GraphQlSource.SchemaResourceBuilder builder = customize(
                QueryFields.builder("Product").id("id", "id").build(),
                QueryFields.builder("Order").id("id", "id").build(),
                QueryFields.builder().id("id", "id").build());

        ArgumentCaptor<Resource> resources = ArgumentCaptor.forClass(Resource.class);
        verify(builder, times(2)).schemaResources(resources.capture());
        assertThat(resources.getAllValues()).extracting(r -> r.getContentAsString(StandardCharsets.UTF_8))
                .anySatisfy(sdl -> assertThat(sdl).contains("input ProductFilter"))
                .anySatisfy(sdl -> assertThat(sdl).contains("input OrderFilter"));
    }

    @Test
    void twoBeansForOneTypeAreRefused() {
        assertThatIllegalStateException()
                .isThrownBy(() -> customize(QueryFields.builder("Product").id("id", "id").build(),
                        QueryFields.builder("Product").id("id", "id").build()))
                .withMessageContaining("Product");
    }

    private static GraphQlSource.SchemaResourceBuilder customize(QueryFields... fields) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        for (int i = 0; i < fields.length; i++) {
            beans.registerSingleton("fields" + i, fields[i]);
        }
        GraphQlSource.SchemaResourceBuilder builder = mock(GraphQlSource.SchemaResourceBuilder.class);
        new DataPlatformServiceAutoConfiguration().dataPlatformQuerySchema(beans.getBeanProvider(QueryFields.class))
                .customize(builder);
        return builder;
    }
}
