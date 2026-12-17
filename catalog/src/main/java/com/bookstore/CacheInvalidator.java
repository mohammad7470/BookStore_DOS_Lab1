package com.bookstore;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

// Server-push cache consistency: before the primary catalog writes a book to
// its database, it tells the Frontend to remove that book from its in-memory
// cache (REST call: DELETE {FRONTEND_URL}/internal/cache/{id}).
//
// FRONTEND_URL         address of the Frontend (e.g. http://frontend:8080);
//                      if it is not set, no invalidations are sent
// INVALIDATE_ENABLED   "false" turns invalidations off (used only to measure
//                      their cost; with the cache on, this allows stale data)
public class CacheInvalidator {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();

    private final String frontendUrl;
    private final boolean enabled;
    private final String tag;

    public CacheInvalidator(String tag) {
        this.tag = tag;

        String url = System.getenv().getOrDefault("FRONTEND_URL", "").trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        this.frontendUrl = url;

        String flag = System.getenv().getOrDefault("INVALIDATE_ENABLED", "true").trim();
        this.enabled = !frontendUrl.isEmpty() && !flag.equalsIgnoreCase("false");
    }

    public String describe() {
        return enabled ? "ON (frontend = " + frontendUrl + ")" : "OFF";
    }

    // Sends the invalidate request and waits for the answer. "when" is only
    // used in the log ("before write" / "after write").
    // If the Frontend cannot be reached, the write goes on: the cache lives
    // inside the Frontend process, so a Frontend that is down has no cache.
    public void invalidate(int bookId, String when) {

        if (!enabled) {
            return;
        }

        String url = frontendUrl + "/internal/cache/" + bookId;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .DELETE()
                .build();

        try {
            HttpResponse<String> response = client.send(
                    request, HttpResponse.BodyHandlers.ofString());

            System.out.println(tag + " -> frontend: invalidate book " + bookId
                    + " (" + when + ") => HTTP " + response.statusCode());

        } catch (IOException e) {
            System.out.println(tag + " -> frontend: invalidate book " + bookId
                    + " (" + when + ") => FAILED (frontend unreachable)");

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
