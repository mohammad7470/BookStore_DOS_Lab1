package com.bookstore;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;

// Primary-backup replication of the catalog (remote-write protocol):
// - reads are served locally by every replica;
// - writes are executed by the primary, which sends the FINAL state of the
//   book to the backup and waits for its confirmation;
// - a backup that receives a client write forwards it to the primary.
//
// The role comes from environment variables:
// - primary: BACKUP_URL is set (e.g. http://catalog2:8081), PRIMARY_URL is not
// - backup:  PRIMARY_URL is set (e.g. http://catalog:8081)
public class Replicator {

    // Timeouts so that a hung replica cannot block the other one forever
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();

    private final String primaryUrl = System.getenv().getOrDefault("PRIMARY_URL", "").trim();
    private final String backupUrl = System.getenv().getOrDefault("BACKUP_URL", "").trim();

    // Writes on the primary run one at a time (fair lock: in arrival order),
    // so the backup receives the updates in the same order
    private final ReentrantLock writeLock = new ReentrantLock(true);

    private final String tag;

    public Replicator(String tag) {
        this.tag = tag;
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

    // Primary only: send the final state of a book to the backup and wait.
    // Returns true if the backup confirmed (or if there is no backup).
    public boolean sendToBackup(int id, int quantity, int price) {

        if (backupUrl.isEmpty()) {
            return true;
        }

        String path = "/internal/replicate/" + id
                + "?quantity=" + quantity + "&price=" + price;

        try {
            HttpResponse<String> response = put(backupUrl + path);

            System.out.println(tag + " -> backup: PUT " + path
                    + " => HTTP " + response.statusCode());

            return response.statusCode() == 200;

        } catch (IOException e) {
            System.out.println(tag + " -> backup: PUT " + path
                    + " => FAILED (backup unreachable)");
            return false;

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println(tag + " -> backup: PUT " + path
                    + " => FAILED (interrupted)");
            return false;
        }
    }

    // Backup only: forward a client write (path + query string) to the primary
    // and return the primary's answer as it is
    public HttpResponse<String> forwardToPrimary(String pathAndQuery)
            throws IOException, InterruptedException {

        try {
            HttpResponse<String> response = put(primaryUrl + pathAndQuery);

            System.out.println(tag + " -> primary: PUT " + pathAndQuery
                    + " => HTTP " + response.statusCode());

            return response;

        } catch (IOException e) {
            System.out.println(tag + " -> primary: PUT " + pathAndQuery
                    + " => FAILED (primary unreachable)");
            throw e;
        }
    }

    private HttpResponse<String> put(String url)
            throws IOException, InterruptedException {

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .PUT(HttpRequest.BodyPublishers.noBody())
                .build();

        return client.send(
                request,
                HttpResponse.BodyHandlers.ofString());
    }
}
