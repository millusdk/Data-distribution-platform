package com.example.dataplatform.service.it;

import com.example.dataplatform.service.DocumentRepository;
import com.example.dataplatform.service.DocumentRepositoryFactory;
import com.example.dataplatform.service.query.QueryFields;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/** A service as a system team would write one: a repository over its index alias ({@code it.alias}). */
@SpringBootApplication
public class ServiceTestApplication {

    @Bean
    QueryFields itemFields() {
        return QueryFields.builder("Item")
                .id("id", "id")
                .string("name", "name.keyword", "name")
                .number("price", "price")
                .string("category", "category")
                .build();
    }

    @Bean
    DocumentRepository<Item> items(DocumentRepositoryFactory factory, QueryFields itemFields,
            @Value("${it.alias}") String alias) {
        return factory.create(alias, Item.class, itemFields, "name");
    }
}
