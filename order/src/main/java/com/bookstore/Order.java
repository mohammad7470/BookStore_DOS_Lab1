package com.bookstore;

// One row of the orders table. Used to send a saved order from the primary
// order replica to the backup (converted to JSON with Gson).
public class Order {

    private final int id;
    private final int bookId;
    private final String title;
    private final int price;
    private final String orderedAt;

    public Order(int id, int bookId, String title, int price, String orderedAt) {
        this.id = id;
        this.bookId = bookId;
        this.title = title;
        this.price = price;
        this.orderedAt = orderedAt;
    }

    public int getId() {
        return id;
    }

    public int getBookId() {
        return bookId;
    }

    public String getTitle() {
        return title;
    }

    public int getPrice() {
        return price;
    }

    public String getOrderedAt() {
        return orderedAt;
    }
}
