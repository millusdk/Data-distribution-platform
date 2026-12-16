package com.example.loader;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Loader for the example system. There is no code per entity type: each type is configured
 * with the URL it is fetched from (see application.yml), and the JSON the internal system
 * returns is stored as is.
 */
@SpringBootApplication
public class ExampleLoaderApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExampleLoaderApplication.class, args);
    }
}
