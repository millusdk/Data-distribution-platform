package com.example.dataplatform.loader.it;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/** A loader as a system team would write one, with {@link FakeSource} as its internal system. */
@SpringBootApplication
public class LoaderTestApplication {

    @Bean
    FakeSource fakeSource() {
        return new FakeSource();
    }
}
