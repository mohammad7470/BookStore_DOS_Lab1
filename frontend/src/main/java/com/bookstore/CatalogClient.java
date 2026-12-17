package com.bookstore;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

public class CatalogClient {

        // Timeouts so that a hung Catalog cannot block the Frontend forever
        private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
        private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

        private final HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(CONNECT_TIMEOUT)
                        .build();
        

        // private static final String CATALOG_URL = "http://localhost:8081";// for
        // localhost
        private static final String CATALOG_URL = System.getenv().getOrDefault(
                
                        "CATALOG_URL",
                        "http://localhost:8081");// for docker-compose

        public HttpResponse<String> getBookInfo(String id)
                        throws IOException, InterruptedException {

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(CATALOG_URL + "/info/" + id))
                                .timeout(REQUEST_TIMEOUT)
                                .GET()
                                .build();

                return client.send(
                                request,
                                HttpResponse.BodyHandlers.ofString());
        }

        public HttpResponse<String> searchBooks(String topic)
                        throws IOException, InterruptedException {

                String encodedTopic = URLEncoder
                                .encode(topic, StandardCharsets.UTF_8)
                                .replace("+", "%20");

                String url = CATALOG_URL + "/search/" + encodedTopic;

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(url))
                                .timeout(REQUEST_TIMEOUT)
                                .GET()
                                .build();

                return client.send(
                                request,
                                HttpResponse.BodyHandlers.ofString());
        }
}
