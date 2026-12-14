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
        private static final String ORDER_URL = System.getenv().getOrDefault(
                        "ORDER_URL",
                        "http://localhost:8082");

        public HttpResponse<String> purchaseBook(int id)
                        throws IOException, InterruptedException {

                String url = ORDER_URL + "/purchase/" + id;

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(url))
                                .timeout(REQUEST_TIMEOUT)
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build();

                return client.send(
                                request,
                                HttpResponse.BodyHandlers.ofString());
        }
}