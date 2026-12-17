package com.example.dataplatform.loader.it;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import org.springframework.boot.builder.SpringApplicationBuilder;

/** Outside local development the loader only checks its queues: a missing one stops it. */
class MissingTopologyIT {

    @Test
    void aLoaderWhoseQueueDoesNotExistDoesNotStart() {
        SpringApplicationBuilder loader = new SpringApplicationBuilder(LoaderTestApplication.class).properties(
                "dataplatform.loader.system=it-missing",
                "dataplatform.loader.entity-type=item",
                "spring.rabbitmq.host=" + Infrastructure.RABBIT.getHost(),
                "spring.rabbitmq.port=" + Infrastructure.RABBIT.getAmqpPort(),
                "spring.rabbitmq.username=" + Infrastructure.RABBIT.getAdminUsername(),
                "spring.rabbitmq.password=" + Infrastructure.RABBIT.getAdminPassword(),
                "spring.elasticsearch.uris=http://" + Infrastructure.ELASTICSEARCH.getHttpHostAddress());

        assertThatThrownBy(loader::run).hasStackTraceContaining("Queue dp.it-missing.item does not exist");
    }
}
