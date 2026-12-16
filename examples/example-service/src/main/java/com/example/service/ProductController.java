package com.example.service;

import java.util.Optional;

import com.example.dataplatform.service.DocumentPage;
import com.example.dataplatform.service.DocumentQuery;
import com.example.dataplatform.service.DocumentRepository;

import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

@Controller
class ProductController {

    private final DocumentRepository<Product> products;

    ProductController(DocumentRepository<Product> products) {
        this.products = products;
    }

    @QueryMapping
    Optional<Product> product(@Argument String id) {
        return products.findById(id);
    }

    @QueryMapping
    DocumentPage<Product> products(@Argument String search, @Argument Integer page, @Argument Integer size) {
        return products.search(DocumentQuery.text(search, page, size));
    }
}
