package com.bookstore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.IOException;
import java.time.Duration;

public class CatalogClient {

        // Timeouts so that a hung Catalog cannot block the Order service forever
        private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
        private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

        private final HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(CONNECT_TIMEOUT)
                        .build();

        private static final String CATALOG_URL = System.getenv().getOrDefault(
                        "CATALOG_URL",
                        "http://localhost:8081");

        public HttpResponse<String> getBookInfo(int id)
                        throws IOException, InterruptedException {

                String url = CATALOG_URL + "/info/" + id;

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(url))
                                .timeout(REQUEST_TIMEOUT)
                                .GET()
                                .build();

                return client.send(
                                request,
                                HttpResponse.BodyHandlers.ofString());
        }

        public HttpResponse<String> decreaseStock(int id)
                        throws IOException, InterruptedException {

                String url = CATALOG_URL + "/update/stock/" + id + "?change=-1";

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(url))
                                .timeout(REQUEST_TIMEOUT)
                                .PUT(HttpRequest.BodyPublishers.noBody())
                                .build();

                return client.send(
                                request,
                                HttpResponse.BodyHandlers.ofString());
        }

        public HttpResponse<String> increaseStock(int id)
                        throws IOException, InterruptedException {

                String url = CATALOG_URL + "/update/stock/" + id
                                + "?change=1";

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