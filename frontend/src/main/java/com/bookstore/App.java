package com.bookstore;

import java.io.IOException;
import java.net.http.HttpResponse;


import static spark.Spark.*;

public class App {

    public static void main(String[] args) {

        port(8080);

        // Log every incoming request and the HTTP status of its response
        before((req, res) -> System.out.println("[Frontend] " + req.requestMethod() + " " + req.uri()));
        after((req, res) -> System.out.println("[Frontend]   -> HTTP " + res.status()));

        CatalogClient catalog = new CatalogClient();
        OrderClient order = new OrderClient();

        // In-memory cache of book lookups (read requests only)
        BookCache cache = new BookCache();

        get("/info/:id", (req, res) -> {

            res.type("application/json");

            int id;

            try {
                id = Integer.parseInt(req.params(":id"));
            } catch (NumberFormatException e) {
                res.status(400);
                return "{\"error\":\"Invalid book ID\"}";
            }

            // 1. Try the cache first
            if (cache.isEnabled()) {
                String cached = cache.get(id);

                if (cached != null) {
                    System.out.println("[Frontend] cache HIT  book " + id);
                    res.header("X-Cache", "HIT");
                    return cached;
                }
            }

            // 2. Cache miss: remember the version, then ask a catalog replica
            long version = cache.versionOf(id);

            try {
                HttpResponse<String> response = catalog.getBookInfo(String.valueOf(id));

                res.status(response.statusCode());

                if (cache.isEnabled()) {
                    res.header("X-Cache", "MISS");

                    // 3. Store the answer, unless the book was invalidated meanwhile
                    if (response.statusCode() == 200) {
                        boolean stored = cache.putIfUnchanged(id, response.body(), version);
                        System.out.println("[Frontend] cache MISS book " + id
                                + (stored ? " -> stored" : " -> not stored (invalidated meanwhile)"));
                    }
                }

                return response.body();

            } catch (IOException e) {
                res.status(502);
                return "{\"error\":\"Catalog service unavailable\"}";

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                res.status(503);
                return "{\"error\":\"Request interrupted\"}";
            }
        });

        get("/search/:topic", (req, res) -> {

            res.type("application/json");

            String topic = req.params(":topic");

            try {
                HttpResponse<String> response = catalog.searchBooks(topic);

                res.status(response.statusCode());

                return response.body();

            } catch (IOException e) {
                res.status(502);
                return "{\"error\":\"Catalog service unavailable\"}";

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                res.status(503);
                return "{\"error\":\"Request interrupted\"}";
            }
        });

        post("/purchase/:id", (req, res) -> {

            res.type("application/json");

            int id;

            try {
                id = Integer.parseInt(req.params(":id"));
            } catch (NumberFormatException e) {
                res.status(400);
                return "{\"error\":\"Invalid book ID\"}";
            }

            if (id <= 0) {
                res.status(400);
                return "{\"error\":\"Invalid book ID\"}";
            }

            try {
                HttpResponse<String> response = order.purchaseBook(id);

                res.status(response.statusCode());

                return response.body();

            } catch (IOException e) {
                res.status(502);
                return "{\"error\":\"Order service unavailable\"}";

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                
                res.status(503);
                return "{\"error\":\"Request interrupted\"}";
            }
        });

        // Internal endpoint for cache consistency (server push): the primary
        // catalog calls it before writing a book, and the book is removed
        // from the cache
        delete("/internal/cache/:id", (req, res) -> {

            res.type("application/json");

            int id;

            try {
                id = Integer.parseInt(req.params(":id"));
            } catch (NumberFormatException e) {
                res.status(400);
                return "{\"error\":\"Invalid book ID\"}";
            }

            boolean wasCached = cache.invalidate(id);

            System.out.println("[Frontend] invalidate book " + id
                    + (wasCached ? " (removed from cache)" : " (was not cached)"));

            return "{\"message\":\"Invalidated\",\"id\":" + id
                    + ",\"wasCached\":" + wasCached + "}";
        });

        System.out.println("Frontend started on port 8080");
    }
}
