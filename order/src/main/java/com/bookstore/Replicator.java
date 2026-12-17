package com.bookstore;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;

import com.google.gson.Gson;

// Primary-backup replication of the order service (remote-write protocol):
// - the primary performs the purchase, saves the order and sends the saved
//   order row to the backup, then waits for its confirmation;
// - a backup that receives a purchase forwards it to the primary.
//
// The role comes from environment variables:
// - primary: BACKUP_URL is set (e.g. http://order2:8082), PRIMARY_URL is not
// - backup:  PRIMARY_URL is set (e.g. http://order:8082)
public class Replicator {

    // Timeouts so that a hung replica cannot block the other one forever.
    // A forwarded purchase makes several calls, so it gets a longer timeout.
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REPLICATE_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration FORWARD_TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();

    private final Gson gson = new Gson();

    private final String primaryUrl = System.getenv().getOrDefault("PRIMARY_URL", "").trim();
    private final String backupUrl = System.getenv().getOrDefault("BACKUP_URL", "").trim();

    // Saving an order and sending it to the backup run one at a time
    // (fair lock: in arrival order), so the backup receives them in order
    private final ReentrantLock writeLock = new ReentrantLock(true);

    private final String tag;

    public Replicator(String tag) {
        this.tag = tag;
    }

    public String getTag() {
        return tag;
    }

    // A replica that knows a primary is a backup
    public boolean isBackup() {
        return !primaryUrl.isEmpty();
    }

    public String describeRole() {
        if (isBackup()) {
            return "BACKUP (primary = " + primaryUrl + ")";
        }
        if (backupUrl.isEmpty()) {
            return "PRIMARY (no backup configured)";
        }
        return "PRIMARY (backup = " + backupUrl + ")";
    }

    public void lockWrites() {
        writeLock.lock();
    }

    public void unlockWrites() {
        writeLock.unlock();
    }

    // Primary only: send a saved order row to the backup and wait.
    // Returns true if the backup confirmed (or if there is no backup).
    public boolean sendToBackup(Order order) {

        if (backupUrl.isEmpty()) {
            return true;
        }

        String path = "/internal/replicate/" + order.getId();
        String body = gson.toJson(order);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(backupUrl + path))
                .timeout(REPLICATE_TIMEOUT)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();

        try {
            HttpResponse<String> response = client.send(
                    request,
                    HttpResponse.BodyHandlers.ofString());

            System.out.println(tag + " -> backup: PUT " + path + " " + body
                    + " => HTTP " + response.statusCode());

            return response.statusCode() == 200;

        } catch (IOException e) {
            System.out.println(tag + " -> backup: PUT " + path + " " + body
                    + " => FAILED (backup unreachable)");
            return false;

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println(tag + " -> backup: PUT " + path + " " + body
                    + " => FAILED (interrupted)");
            return false;
        }
    }

    // Backup only: forward a client purchase to the primary and return the
    // primary's answer as it is
    public HttpResponse<String> forwardToPrimary(String path)
            throws IOException, InterruptedException {

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(primaryUrl + path))
                .timeout(FORWARD_TIMEOUT)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        try {
            HttpResponse<String> response = client.send(
                    request,
                    HttpResponse.BodyHandlers.ofString());

            System.out.println(tag + " -> primary: POST " + path
                    + " => HTTP " + response.statusCode());

            return response;

        } catch (IOException e) {
            System.out.println(tag + " -> primary: POST " + path
                    + " => FAILED (primary unreachable)");
            throw e;
        }
    }
}
