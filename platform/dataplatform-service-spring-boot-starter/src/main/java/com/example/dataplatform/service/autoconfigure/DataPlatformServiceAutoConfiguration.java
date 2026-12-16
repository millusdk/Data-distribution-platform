package com.example.dataplatform.service.autoconfigure;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.service.DataPlatformExceptionResolver;
import com.example.dataplatform.service.DocumentRepositoryFactory;
import com.example.dataplatform.service.IndexInitializer;
import com.example.dataplatform.service.QueryCostInstrumentation;
import com.example.dataplatform.service.QueryDepthInstrumentation;
import com.example.dataplatform.service.ServiceProperties;
import com.example.dataplatform.service.query.SearchArgumentParser;
import graphql.analysis.MaxQueryDepthInstrumentation;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.graphql.autoconfigure.GraphQlSourceBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.graphql.ExecutionGraphQlService;

/**
 * Common setup for data platform GraphQL services: repository factory, shared schema types,
 * error handling and query limits.
 */
@AutoConfiguration
@ConditionalOnClass({ ExecutionGraphQlService.class, ElasticsearchClient.class })
@EnableConfigurationProperties(ServiceProperties.class)
public class DataPlatformServiceAutoConfiguration {

    /** Shared schema types (e.g. {@code PageInfo}), available to every service's schema. */
    static final String COMMON_SCHEMA = "dataplatform/graphql/common.graphqls";

    @Bean
    @ConditionalOnMissingBean
    DocumentRepositoryFactory documentRepositoryFactory(ElasticsearchClient client, ServiceProperties properties) {
        return new DocumentRepositoryFactory(client, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    SearchArgumentParser searchArgumentParser(ServiceProperties properties) {
        return new SearchArgumentParser(properties.maxFilterDepth(), properties.maxFilterConditions(),
                properties.maxInputLength(), properties.minPrefixLength());
    }

    @Bean
    @ConditionalOnMissingBean
    IndexInitializer dataPlatformIndexInitializer(ElasticsearchClient client, ResourceLoader resourceLoader,
            ServiceProperties properties) {
        return new IndexInitializer(client, resourceLoader, properties.indexes());
    }

    @Bean
    GraphQlSourceBuilderCustomizer dataPlatformCommonSchema() {
        return builder -> builder.schemaResources(new ClassPathResource(COMMON_SCHEMA));
    }

    @Bean
    @ConditionalOnMissingBean
    DataPlatformExceptionResolver dataPlatformExceptionResolver() {
        return new DataPlatformExceptionResolver();
    }

    @Bean
    @ConditionalOnMissingBean(MaxQueryDepthInstrumentation.class)
    QueryDepthInstrumentation queryDepthInstrumentation(ServiceProperties properties) {
        return new QueryDepthInstrumentation(properties.maxQueryDepth());
    }

    /** Rejects operations with too many top-level fields or a too high estimated cost. */
    @Bean
    @ConditionalOnMissingBean
    QueryCostInstrumentation queryCostInstrumentation(ServiceProperties properties) {
        return new QueryCostInstrumentation(properties);
    }
}
