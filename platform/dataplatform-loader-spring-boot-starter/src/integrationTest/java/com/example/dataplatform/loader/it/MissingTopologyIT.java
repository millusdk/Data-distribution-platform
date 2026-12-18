package com.example.dataplatform.loader.it;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import org.springframework.boot.builder.SpringApplicationBuilder;

/** A loader only checks its topology: a missing queue or refresh exchange stops the startup. */
class MissingTopologyIT {

    @Test
    void aLoaderWhoseQueueDoesNotExistDoesNotStart() {
        assertThatThrownBy(loader("it-missing")::run)
                .hasStackTraceContaining("Queue dp.it-missing.item does not exist");
    }

    @Test
    void aLoaderWhoseRefreshExchangeDoesNotExistDoesNotStart() {
        Infrastructure.importTopology("it-no-refresh-exchange-topology.json");

        assertThatThrownBy(loader("it-no-refresh")::run)
                .hasStackTraceContaining("Exchange dp.it-no-refresh.refresh does not exist");
    }

    private static SpringApplicationBuilder loader(String system) {
        return new SpringApplicationBuilder(LoaderTestApplication.class).properties(
                "dataplatform.loader.system=" + system,
                "dataplatform.loader.entity-type=item",
                "spring.rabbitmq.host=" + Infrastructure.RABBIT.getHost(),
                "spring.rabbitmq.port=" + Infrastructure.RABBIT.getAmqpPort(),
                "spring.rabbitmq.username=" + Infrastructure.RABBIT.getAdminUsername(),
                "spring.rabbitmq.password=" + Infrastructure.RABBIT.getAdminPassword(),
                "spring.elasticsearch.uris=http://" + Infrastructure.ELASTICSEARCH.getHttpHostAddress());
    }
}
