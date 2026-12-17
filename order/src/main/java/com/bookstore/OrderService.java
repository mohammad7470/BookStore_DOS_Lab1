package com.bookstore;

import java.io.IOException;
import java.net.http.HttpResponse;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.sql.SQLException;

public class OrderService {

    // Returned when the backup order replica does not confirm (HTTP 503)
    public static final String BACKUP_FAILED =
            "Purchase cancelled: backup order replica did not confirm";

    private final CatalogClient catalogClient;
    private final Replicator replicator;
    private final OrderRepository orderRepository = new OrderRepository();

    public OrderService(CatalogClient catalogClient, Replicator replicator) {
        this.catalogClient = catalogClient;
        this.replicator = replicator;
    }

    public String purchaseBook(int id)
            throws IOException, InterruptedException, SQLException {

        // 1. Validate book ID
        if (id <= 0) {
            return "Invalid book ID";
        }

        // 2. Request book information from Catalog
        HttpResponse<String> response = catalogClient.getBookInfo(id);

        if (response.statusCode() == 404) {
            return "Book not found";
        }

        if (response.statusCode() != 200) {
            return "Failed to retrieve book information";
        }

        // 3. Parse JSON response
        JsonObject book = JsonParser
                .parseString(response.body())
                .getAsJsonObject();

        String title = book.get("title").getAsString();
        int quantity = book.get("quantity").getAsInt();
        int price = book.get("price").getAsInt();

        // 4. Check availability
        if (quantity <= 0) {
            return "Book is out of stock";
        }

        // 5. Request stock decrease
        HttpResponse<String> updateResponse = catalogClient.decreaseStock(id);

        // 6. Verify the stock update
        if (updateResponse.statusCode() == 200) {

            try {

                if ("true".equalsIgnoreCase(
                        System.getenv("SIMULATE_ORDER_DB_FAILURE"))) {

                    throw new SQLException("Simulated order database failure");
                }

                // Save the order and send the saved row to the backup, one
                // purchase at a time so the backup receives them in order
                replicator.lockWrites();
                try {
                    Order saved = orderRepository.saveOrder(id, title, price);

                    if (!replicator.sendToBackup(saved)) {

                        // Failure policy A: undo the order and give the stock
                        // back to the catalog (compensation, like Lab 1)
                        orderRepository.deleteOrder(saved.getId());

                        System.out.println(replicator.getTag()
                                + " backup did not confirm -> UNDO order " + saved.getId()
                                + " (book " + id + ")");

                        restoreStockAfterUndo(id);

                        return BACKUP_FAILED;
                    }
                } finally {
                    replicator.unlockWrites();
                }

                // Required by the lab: print a message when a book is bought
                System.out.println("bought book " + title);

                return "bought book " + title;

            } catch (SQLException e) {

                // Attempt to restore the deducted stock
                try {
                    HttpResponse<String> restoreResponse = catalogClient.increaseStock(id);

                    if (restoreResponse.statusCode() == 200) {
                        System.err.println(
                                "Order save failed. Stock restored for book " + id);
                    } else {
                        System.err.println(
                                "CRITICAL: Stock restoration failed. HTTP "
                                        + restoreResponse.statusCode());
                    }

                } catch (IOException | InterruptedException restoreError) {

                    System.err.println(
                            "CRITICAL: Could not restore stock for book " + id);

                    e.addSuppressed(restoreError);

                    if (restoreError instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                }

                throw e;
            }
        }

        if (updateResponse.statusCode() == 409) {
            return "Purchase failed: insufficient stock";
        }

        return "Purchase failed: stock update was unsuccessful";
    }

    // Gives the deducted copy back to the catalog after an undone order
    private void restoreStockAfterUndo(int id) {

        try {
            HttpResponse<String> restoreResponse = catalogClient.increaseStock(id);

            System.out.println(replicator.getTag()
                    + " -> catalog: restore stock of book " + id
                    + " => HTTP " + restoreResponse.statusCode());

        } catch (IOException e) {
            System.err.println(replicator.getTag()
                    + " CRITICAL: Could not restore stock for book " + id);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println(replicator.getTag()
                    + " CRITICAL: Could not restore stock for book " + id);
        }
    }
}
