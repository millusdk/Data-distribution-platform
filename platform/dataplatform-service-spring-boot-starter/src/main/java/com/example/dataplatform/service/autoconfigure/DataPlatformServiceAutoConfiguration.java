package com.example.dataplatform.service.autoconfigure;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.dataplatform.service.DataPlatformExceptionResolver;
import com.example.dataplatform.service.DocumentRepositoryFactory;
import com.example.dataplatform.service.IndexVerifier;
import com.example.dataplatform.service.QueryCostInstrumentation;
import com.example.dataplatform.service.QueryDepthInstrumentation;
import com.example.dataplatform.service.ServiceProperties;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.QuerySchema;
import com.example.dataplatform.service.query.SearchArgumentParser;
import graphql.analysis.MaxQueryDepthInstrumentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.graphql.autoconfigure.GraphQlSourceBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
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

    private static final Logger log = LoggerFactory.getLogger(DataPlatformServiceAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    DocumentRepositoryFactory documentRepositoryFactory(ElasticsearchClient client, ServiceProperties properties,
            IndexVerifier indexVerifier, SearchArgumentParser searchArgumentParser) {
        return new DocumentRepositoryFactory(client, properties, indexVerifier, searchArgumentParser);
    }

    @Bean
    @ConditionalOnMissingBean
    SearchArgumentParser searchArgumentParser(ServiceProperties properties) {
        return new SearchArgumentParser(properties.maxFilterDepth(), properties.maxFilterConditions(),
                properties.maxInputLength(), properties.minPrefixLength());
    }

    @Bean
    @ConditionalOnMissingBean
    IndexVerifier dataPlatformIndexVerifier(ElasticsearchClient client, ServiceProperties properties) {
        return new IndexVerifier(client, properties);
    }

    @Bean
    GraphQlSourceBuilderCustomizer dataPlatformCommonSchema() {
        return builder -> builder.schemaResources(new ClassPathResource(COMMON_SCHEMA));
    }

    /**
     * Adds the page type, filter input, sort input and sort enum of every {@link QueryFields} bean with a
     * type name to the schema (see {@link QuerySchema}), so they always match the fields.
     */
    @Bean
    GraphQlSourceBuilderCustomizer dataPlatformQuerySchema(ObjectProvider<QueryFields> queryFields) {
        return builder -> {
            Set<String> typeNames = new HashSet<>();
            queryFields.orderedStream().filter(fields -> fields.typeName().isPresent()).forEach(fields -> {
                String typeName = fields.typeName().get();
                if (!typeNames.add(typeName)) {
                    throw new IllegalStateException("More than one QueryFields bean for the GraphQL type " + typeName);
                }
                String sdl = QuerySchema.of(fields);
                log.debug("Generated query types for {}:\n{}", typeName, sdl);
                builder.schemaResources(new ByteArrayResource(sdl.getBytes(StandardCharsets.UTF_8),
                        "query types generated for " + typeName));
            });
        };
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
