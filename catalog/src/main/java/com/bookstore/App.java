package com.bookstore;

import static spark.Spark.after;
import static spark.Spark.before;
import static spark.Spark.get;
import static spark.Spark.port;
import static spark.Spark.put;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.SQLException;
//import java.util.List;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;

import spark.Request;
import spark.Response;

public class App {
    public static void main(String[] args) throws SQLException {
        // Database.createBooksTable();
        // System.out.println("Catalog Service");

        // CatalogRepository catalogRepository = new CatalogRepository();
        // catalogRepository.seedBooks();

        // Book book = catalogRepository.findBookById(1);

        // if (book != null) {
        // System.out.println("Title: " + book.getTitle());
        // System.out.println("Price: " + book.getPrice());
        // System.out.println("Quantity: " + book.getQuantity());
        // }

        // boolean priceUpdated = catalogRepository.updatePrice(1, 80);
        // boolean stockUpdated = catalogRepository.updateStock(1, -1);

        // System.out.println("Price updated: " + priceUpdated);
        // System.out.println("Stock updated: " + stockUpdated);

        // Book updatedBook = catalogRepository.findBookById(1);

        // if (updatedBook != null) {
        // System.out.println("Updated Title: " + updatedBook.getTitle());
        // System.out.println("Updated Price: " + updatedBook.getPrice());
        // System.out.println("Updated Quantity: " + updatedBook.getQuantity());
        // }

        // // List<Book> books = catalogRepository.findBooksByTopic("distributed
        // systems");

        // // for (Book b : books) {
        // // System.out.println("Title: " + b.getTitle());
        // // System.out.println("Price: " + b.getPrice());
        // // System.out.println("Quantity: " + b.getQuantity());
        // // }

        Database.createBooksTable();

        CatalogRepository catalog = new CatalogRepository();
        catalog.seedBooks();

        Gson gson = new Gson();// to convert Java objects to JSON

        port(8081);// open port 8081 for the catalog service

        // Replica identity: lets us tell the replicas apart in the logs
        // (set REPLICA_ID for each container; the default is 1)
        String replicaId = System.getenv().getOrDefault("REPLICA_ID", "1");
        String tag = "[Catalog-" + replicaId + "]";

        // Log every incoming request and the HTTP status of its response
        before((req, res) -> System.out.println(tag + " " + req.requestMethod() + " " + req.uri()
                + (req.queryString() != null ? "?" + req.queryString() : "")));
        after((req, res) -> System.out.println(tag + "   -> HTTP " + res.status()));

        // Primary-backup replication (role comes from PRIMARY_URL / BACKUP_URL)
        Replicator replicator = new Replicator(tag);

        // Cache consistency: the primary tells the Frontend to drop a book from
        // its cache before writing it (server push)
        CacheInvalidator invalidator = new CacheInvalidator(tag);

        // Define a route to get book information by ID
        // the flow of the request is as follows:
        // 1. The client sends a GET request to the endpoint /info/:id,
        // where :id is a placeholder for the book ID.
        // 2. The server extracts the book ID from the request parameters.
        // 3. The server queries the catalog repository to find the book with the
        // specified ID.
        // 4. If the book is found, the server converts the book object to JSON
        // format and sends it back to the client as the response.
        get("/info/:id", (req, res) -> {

            res.type("application/json");

            int id;

            try {
                id = Integer.parseInt(req.params(":id"));
            } catch (NumberFormatException e) {
                res.status(400);
                return "{\"error\":\"Invalid book ID\"}";
            }

            Book book = catalog.findBookById(id);

            if (book == null) {
                res.status(404);
                return "{\"error\":\"Book not found\"}";
            }

            return gson.toJson(book);
        });

        get("/search/:topic", (req, res) -> {

            res.type("application/json");

            String topic = req.params(":topic");

            List<Book> books = catalog.findBooksByTopic(topic);

            List<Map<String, Object>> results = new ArrayList<>();

            for (Book book : books) {
                results.add(Map.of(
                        "id", book.getId(),
                        "title", book.getTitle()));
            }

            return gson.toJson(results);
        });

        // we will use terminal to test the update price endpoint, because
        // the browser does not allow us to send PUT requests directly. We can use the
        // following command in terminal:
        // curl -X PUT "http://localhost:8081/update/price/1?
        put("/update/price/:id", (req, res) -> {

            res.type("application/json");

            // A backup does not write by itself: it forwards to the primary
            if (replicator.isBackup()) {
                return forwardToPrimary(replicator, req, res);
            }

            int id;
            int newPrice;

            try {
                id = Integer.parseInt(req.params(":id"));
                newPrice = Integer.parseInt(req.queryParams("price"));
            } catch (NumberFormatException e) {
                res.status(400);
                return "{\"error\":\"Invalid ID or price\"}";
            }

            if (newPrice < 0) {
                res.status(400);
                return "{\"error\":\"Price cannot be negative\"}";
            }

            // Primary: one write at a time, so the backup gets them in order
            replicator.lockWrites();
            try {
                // Remove the book from the Frontend cache BEFORE the write
                invalidator.invalidate(id, "before write");

                Book before = catalog.findBookById(id);

                boolean updated = catalog.updatePrice(id, newPrice);

                if (!updated) {
                    res.status(404);
                    return "{\"error\":\"Book not found\"}";
                }

                if (!replicateOrUndo(catalog, replicator, tag, before)) {
                    res.status(503);
                    return "{\"error\":\"Backup replica did not confirm; write cancelled\"}";
                }
            } finally {
                // And once more after both replicas are written: a read that
                // reached a replica during the write may have cached the old value
                invalidator.invalidate(id, "after write");
                replicator.unlockWrites();
            }

            return "{\"message\":\"Price updated successfully\"}";
        });

        put("/update/stock/:id", (req, res) -> {

            res.type("application/json");

            // A backup does not write by itself: it forwards to the primary
            if (replicator.isBackup()) {
                return forwardToPrimary(replicator, req, res);
            }

            int id;
            int change;

            try {
                id = Integer.parseInt(req.params(":id"));
                change = Integer.parseInt(req.queryParams("change"));
            } catch (NumberFormatException e) {
                res.status(400);
                return "{\"error\":\"Invalid ID or change value\"}";
            }

            // Primary: one write at a time, so the backup gets them in order
            replicator.lockWrites();
            try {
                // Remove the book from the Frontend cache BEFORE the write
                invalidator.invalidate(id, "before write");

                Book before = catalog.findBookById(id);

                boolean updated = catalog.updateStock(id, change);

                if (!updated) {
                    res.status(409);
                    return "{\"error\":\"Book not found or insufficient stock\"}";
                }

                if (!replicateOrUndo(catalog, replicator, tag, before)) {
                    res.status(503);
                    return "{\"error\":\"Backup replica did not confirm; write cancelled\"}";
                }
            } finally {
                // And once more after both replicas are written: a read that
                // reached a replica during the write may have cached the old value
                invalidator.invalidate(id, "after write");
                replicator.unlockWrites();
            }

            return "{\"message\":\"Stock updated successfully\"}";
        });

        // Internal replication endpoint (used between the catalog replicas, not by
        // clients). The primary replica decides the result of a write and sends the
        // final state of the book; the backup replica just stores it.
        put("/internal/replicate/:id", (req, res) -> {

            res.type("application/json");

            int id;
            int quantity;
            int price;

            try {
                id = Integer.parseInt(req.params(":id"));
                quantity = Integer.parseInt(req.queryParams("quantity"));
                price = Integer.parseInt(req.queryParams("price"));
            } catch (NumberFormatException e) {
                res.status(400);
                return "{\"error\":\"Invalid ID, quantity or price\"}";
            }

            if (quantity < 0 || price < 0) {
                res.status(400);
                return "{\"error\":\"Quantity and price cannot be negative\"}";
            }

            boolean updated = catalog.setBookState(id, quantity, price);

            if (!updated) {
                res.status(404);
                return "{\"error\":\"Book not found\"}";
            }

            return "{\"message\":\"Replicated successfully\"}";
        });

        System.out.println(tag + " Catalog Service started on port 8081");
        System.out.println(tag + " Replication role: " + replicator.describeRole());
        if (!replicator.isBackup()) {
            System.out.println(tag + " Cache invalidation: " + invalidator.describe());
        }
    }

    // Primary only, called while holding the write lock, after a successful
    // local write: send the final state of the book to the backup.
    // Failure policy A: if the backup does not confirm, undo the local write
    // (restore the state from before the write) and return false.
    private static boolean replicateOrUndo(CatalogRepository catalog, Replicator replicator,
            String tag, Book before) throws SQLException {

        Book after = catalog.findBookById(before.getId());

        if (replicator.sendToBackup(after.getId(), after.getQuantity(), after.getPrice())) {
            return true;
        }

        catalog.setBookState(before.getId(), before.getQuantity(), before.getPrice());

        System.out.println(tag + " backup did not confirm -> UNDO book " + before.getId()
                + " back to quantity=" + before.getQuantity() + ", price=" + before.getPrice());

        return false;
    }

    // Backup only: send a client write to the primary and return its answer.
    // If the primary is down, writes are not possible: answer 503.
    private static String forwardToPrimary(Replicator replicator, Request req, Response res) {

        String pathAndQuery = req.uri()
                + (req.queryString() != null ? "?" + req.queryString() : "");

        try {
            HttpResponse<String> response = replicator.forwardToPrimary(pathAndQuery);

            res.status(response.statusCode());

            return response.body();

        } catch (IOException e) {
            res.status(503);
            return "{\"error\":\"Primary catalog unavailable; writes are not possible\"}";

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            res.status(503);
            return "{\"error\":\"Request interrupted\"}";
        }
    }
}
