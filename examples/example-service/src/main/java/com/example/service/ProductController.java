package com.example.service;

import java.util.Optional;

import com.example.dataplatform.service.DocumentPage;
import com.example.dataplatform.service.DocumentRepository;
import com.example.dataplatform.service.SearchArguments;

import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.Arguments;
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

    /** The repository checks the filter and sort against the product's QueryFields. */
    @QueryMapping
    DocumentPage<Product> products(@Arguments SearchArguments arguments) {
        return products.search(arguments);
    }
}
