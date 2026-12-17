package com.bookstore;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public class OrderClient {

        // Timeouts so that a hung Order cannot block the Frontend forever.
        // Longer request timeout: a purchase makes several calls to Catalog.
        private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
        private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

        private final HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(CONNECT_TIMEOUT)
                        .build();

        // private static final String ORDER_URL = "http://localhost:8082";
        // Order replicas for round-robin load balancing (ORDER_URLS is a
        // comma-separated list; ORDER_URL from Lab 1 still works)
        private final RoundRobin orderReplicas = new RoundRobin(
                        "ORDER_URLS",
                        "ORDER_URL",
                        "http://localhost:8082");

        public OrderClient() {
                System.out.println("[Frontend] order replicas: " + orderReplicas.getUrls());
        }

        public HttpResponse<String> purchaseBook(int id)
                        throws IOException, InterruptedException {

                String url = orderReplicas.nextUrl() + "/purchase/" + id;

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(url))
                                .timeout(REQUEST_TIMEOUT)
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build();

                try {
                        HttpResponse<String> response = client.send(
                                        request,
                                        HttpResponse.BodyHandlers.ofString());

                        System.out.println("[Frontend] -> order: POST " + url
                                        + " => HTTP " + response.statusCode());

                        return response;

                } catch (IOException e) {
                        System.out.println("[Frontend] -> order: POST " + url
                                        + " => FAILED (replica unreachable)");
                        throw e;
                }
        }
}