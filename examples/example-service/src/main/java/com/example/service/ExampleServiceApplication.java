package com.example.service;

import com.example.dataplatform.service.DocumentRepository;
import com.example.dataplatform.service.DocumentRepositoryFactory;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ExampleServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExampleServiceApplication.class, args);
    }

    @Bean
    DocumentRepository<Product> productRepository(DocumentRepositoryFactory factory) {
        return factory.create("dp-example-product", Product.class, "name^3", "description");
    }
}
