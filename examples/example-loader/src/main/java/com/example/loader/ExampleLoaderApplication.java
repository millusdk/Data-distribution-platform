package com.example.loader;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

@SpringBootApplication
public class ExampleLoaderApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExampleLoaderApplication.class, args);
    }

    @Bean
    RestClient exampleSystemClient(RestClient.Builder builder, @Value("${example.system.base-url}") String baseUrl) {
        return builder.baseUrl(baseUrl).build();
    }
}
