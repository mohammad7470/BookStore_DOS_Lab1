package com.bookstore;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

public class OrderRepository {

    // Saves a new order and returns the saved row (with its generated id and
    // timestamp), so the primary can send exactly this row to the backup
    public Order saveOrder(int bookId, String title, int price)
            throws SQLException {

        String sql = """
                INSERT INTO orders (book_id, title, price)
                VALUES (?, ?, ?)
                """;

        // last_insert_rowid() works per connection, so it runs on the same one
        String selectSql = "SELECT * FROM orders WHERE id = last_insert_rowid()";

        try (Connection conn = Database.connect();
                PreparedStatement pstmt = conn.prepareStatement(sql);
                PreparedStatement select = conn.prepareStatement(selectSql)) {

            pstmt.setInt(1, bookId);
            pstmt.setString(2, title);
            pstmt.setInt(3, price);

            pstmt.executeUpdate();

            try (ResultSet rs = select.executeQuery()) {
                rs.next();
                return new Order(
                        rs.getInt("id"),
                        rs.getInt("book_id"),
                        rs.getString("title"),
                        rs.getInt("price"),
                        rs.getString("ordered_at"));
            }
        }
    }

    // Used by replication on the backup: stores the order row exactly as the
    // primary saved it (same id). INSERT OR REPLACE makes it safe to repeat.
    public void insertReplicatedOrder(Order order) throws SQLException {

        String sql = """
                INSERT OR REPLACE INTO orders (id, book_id, title, price, ordered_at)
                VALUES (?, ?, ?, ?, ?)
                """;

        try (Connection conn = Database.connect();
                PreparedStatement pstmt = conn.prepareStatement(sql)) {

            pstmt.setInt(1, order.getId());
            pstmt.setInt(2, order.getBookId());
            pstmt.setString(3, order.getTitle());
            pstmt.setInt(4, order.getPrice());
            pstmt.setString(5, order.getOrderedAt());

            pstmt.executeUpdate();
        }
    }

    // Used by the primary to undo an order the backup did not confirm
    public void deleteOrder(int id) throws SQLException {

        String sql = "DELETE FROM orders WHERE id = ?";

        try (Connection conn = Database.connect();
                PreparedStatement pstmt = conn.prepareStatement(sql)) {

            pstmt.setInt(1, id);

            pstmt.executeUpdate();
        }
    }
}