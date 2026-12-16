package com.example.loader;

import java.util.Optional;
import java.util.OptionalLong;

import com.example.dataplatform.loader.EntityLoader;

import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Fetches products from the example internal system. Everything else (queues, retries,
 * dead-lettering, index creation, versioned writes) is handled by the loader starter.
 */
@Component
class ProductLoader implements EntityLoader<ProductDocument> {

    private final RestClient exampleSystem;

    ProductLoader(RestClient exampleSystemClient) {
        this.exampleSystem = exampleSystemClient;
    }

    @Override
    public String entityType() {
        return "product";
    }

    @Override
    public Optional<ProductDocument> fetch(String entityId) {
        try {
            return Optional.ofNullable(exampleSystem.get()
                    .uri("/api/products/{id}", entityId)
                    .retrieve()
                    .body(ProductDocument.class));
        }
        catch (HttpClientErrorException.NotFound ex) {
            return Optional.empty();
        }
    }

    @Override
    public OptionalLong version(ProductDocument document) {
        return OptionalLong.of(document.version());
    }
}
