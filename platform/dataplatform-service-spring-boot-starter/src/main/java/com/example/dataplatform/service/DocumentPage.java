package com.example.dataplatform.service;

import java.util.List;

/**
 * One page of documents. Map it to a GraphQL type such as
 * {@code type ProductPage { items: [Product!]!, pageInfo: PageInfo! }}.
 */
public record DocumentPage<T>(List<T> items, PageInfo pageInfo) {
}
