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

    private final DocumentRepository<Product> products;
    private final SearchArgumentParser arguments;
    private final QueryFields fields;

    ProductController(DocumentRepository<Product> products, SearchArgumentParser arguments,
            QueryFields productFields) {
        this.products = products;
        this.arguments = arguments;
        this.fields = productFields;
    }

    @QueryMapping
    Optional<Product> product(@Argument String id) {
        return products.findById(id);
    }

    @QueryMapping
    DocumentPage<Product> products(@Argument String search, @Argument Map<String, Object> filter,
            @Argument List<Map<String, Object>> sort, @Argument Integer page, @Argument Integer size,
            @Argument Snapshot snapshot, @Argument String after, @Argument Boolean exactCount) {
        return products.search(new DocumentQuery(search, arguments.filter(fields, filter),
                arguments.sort(fields, sort), page, size, snapshot, after, exactCount));
    }
}
