package com.example.internalsystem;

import java.math.BigDecimal;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ProductController {

    record ProductInput(String name, String description, BigDecimal price) {
    }

    private final ProductStore store;
    private final ChangeEventPublisher publisher;

    ProductController(ProductStore store, ChangeEventPublisher publisher) {
        this.store = store;
        this.publisher = publisher;
    }

    /** The endpoint the loader uses to fetch the current state of a product. */
    @GetMapping("/api/products/{id}")
    ResponseEntity<Product> get(@PathVariable String id) {
        return ResponseEntity.of(store.find(id));
    }

    // --- Demo only: endpoints below simulate changes in the example system. They have no
    // authentication, as this application only stands in for a real internal system. Don't copy
    // them: a real system's admin operations sit behind its own authentication. ---

    @PutMapping("/admin/products/{id}")
    Product put(@PathVariable String id, @RequestBody ProductInput input) {
        Product saved = store.save(id, input.name(), input.description(), input.price());
        publisher.productChanged(id);
        return saved;
    }

    @DeleteMapping("/admin/products/{id}")
    ResponseEntity<Void> delete(@PathVariable String id) {
        if (!store.delete(id)) {
            return ResponseEntity.notFound().build();
        }
        publisher.productChanged(id);
        return ResponseEntity.noContent().build();
    }

    /** Publishes an event for every product, e.g. for the initial load of the platform. */
    @PostMapping("/admin/products/republish")
    ResponseEntity<String> republishAll() {
        var products = store.findAll();
        products.forEach(p -> publisher.productChanged(p.id()));
        return ResponseEntity.accepted().body("Published " + products.size() + " events\n");
    }
}
