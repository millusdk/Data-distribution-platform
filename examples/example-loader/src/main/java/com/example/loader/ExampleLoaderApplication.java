package com.example.loader;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Loader for the products of the example system. It has no code: the entity type is configured
 * with the URL it is fetched from (see application.yml), and the JSON the internal system
 * returns is stored as is.
 */
@SpringBootApplication
public class ExampleLoaderApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExampleLoaderApplication.class, args);
    }
}
