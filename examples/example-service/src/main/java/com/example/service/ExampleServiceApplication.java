package com.example.service;

import com.example.dataplatform.service.DocumentRepository;
import com.example.dataplatform.service.DocumentRepositoryFactory;
import com.example.dataplatform.service.query.QueryFields;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ExampleServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExampleServiceApplication.class, args);
    }

    /**
     * What clients may filter and sort products on, and where it is stored (see
     * infra/elasticsearch/indexes/dp-example-product-000001.json; checked against the index on
     * startup). The service starter generates ProductPage, ProductFilter, ProductSort and
     * ProductSortField from it, which product.graphqls uses.
     */
    @Bean
    QueryFields productFields() {
        return QueryFields.builder("Product")
                .id("id", "id")
                .string("name", "name.keyword", "name")
                .text("description", "description")
                .number("price", "price")
                .dateTime("updatedAt", "updatedAt")
                .description("When the product last changed in the source system.")
                .build();
    }

    @Bean
    DocumentRepository<Product> productRepository(DocumentRepositoryFactory factory, QueryFields productFields) {
        return factory.create("dp-example-product", Product.class, productFields, "name^3", "description");
    }
}
