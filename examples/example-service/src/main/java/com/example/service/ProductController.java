package com.example.service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.dataplatform.service.DocumentPage;
import com.example.dataplatform.service.DocumentQuery;
import com.example.dataplatform.service.DocumentRepository;
import com.example.dataplatform.service.Snapshot;
import com.example.dataplatform.service.query.QueryFields;
import com.example.dataplatform.service.query.SearchArgumentParser;

import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

@Controller
class ProductController {

    /**
     * What clients may filter and sort on, matching ProductFilter and ProductSortField in
     * product.graphqls, and where it is stored (see elasticsearch/product.json).
     */
    static final QueryFields FIELDS = QueryFields.builder()
            .id("id", "id")
            .string("name", "name.keyword", "name")
            .text("description", "description")
            .number("price", "price")
            .dateTime("updatedAt", "updatedAt")
            .build();

    private final DocumentRepository<Product> products;
    private final SearchArgumentParser arguments;

    ProductController(DocumentRepository<Product> products, SearchArgumentParser arguments) {
        this.products = products;
        this.arguments = arguments;
    }

    @QueryMapping
    Optional<Product> product(@Argument String id) {
        return products.findById(id);
    }

    @QueryMapping
    DocumentPage<Product> products(@Argument String search, @Argument Map<String, Object> filter,
            @Argument List<Map<String, Object>> sort, @Argument Integer page, @Argument Integer size,
            @Argument Snapshot snapshot) {
        return products.search(new DocumentQuery(search, arguments.filter(FIELDS, filter),
                arguments.sort(FIELDS, sort), page, size, snapshot));
    }
}
