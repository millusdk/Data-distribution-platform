package com.example.dataplatform.loader.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatException;

import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;

import com.example.dataplatform.loader.HttpJsonEntityLoader;
import com.example.dataplatform.loader.LoaderProperties;
import com.example.dataplatform.loader.TestProperties;
import com.example.dataplatform.loader.UnprocessableEventException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.util.unit.DataSize;
import org.springframework.web.client.RestClient;

/** The loader's timeouts reach the real HTTP client. */
class HttpLoaderTimeoutTest {

    @Test
    void sourceThatAcceptsButNeverAnswersFailsAfterTheReadTimeoutAndIsRetried() throws Exception {
        try (ServerSocket silent = new ServerSocket(0)) {
            var connections = new CopyOnWriteArrayList<Socket>();
            Thread acceptor = Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        connections.add(silent.accept()); // accept, then never answer
                    }
                }
                catch (Exception ignored) {
                    // socket closed at the end of the test
                }
            });
            HttpJsonEntityLoader loader = loader("http://localhost:" + silent.getLocalPort() + "/things/{id}",
                    Duration.ofMillis(300));

            long start = System.nanoTime();
            assertThatException().isThrownBy(() -> loader.fetch("1"))
                    .isNotInstanceOf(UnprocessableEventException.class);
            Duration took = Duration.ofNanos(System.nanoTime() - start);

            assertThat(took).isBetween(Duration.ofMillis(250), Duration.ofSeconds(5));
            for (Socket connection : connections) {
                connection.close();
            }
            acceptor.interrupt();
        }
    }

    private static HttpJsonEntityLoader loader(String sourceUrl, Duration readTimeout) {
        LoaderProperties properties = TestProperties.loader("system", "demo", "entity-type", "thing",
                "source-url", sourceUrl, "http.connect-timeout", "1s", "http.read-timeout", readTimeout.toMillis() + "ms",
                "http.max-response-size", "1KB");
        return DataPlatformLoaderAutoConfiguration.httpLoader(properties, RestClient.builder(),
                ClientHttpRequestFactoryBuilder.detect(), HttpClientSettings.defaults(), null, JsonMapper.builder().build());
    }
}
