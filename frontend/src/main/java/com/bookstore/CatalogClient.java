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
        // Catalog replicas for round-robin load balancing (CATALOG_URLS is a
        // comma-separated list; CATALOG_URL from Lab 1 still works)
        private final RoundRobin catalogReplicas = new RoundRobin(
                        "CATALOG_URLS",
                        "CATALOG_URL",
                        "http://localhost:8081");

        public CatalogClient() {
                System.out.println("[Frontend] catalog replicas: " + catalogReplicas.getUrls());
        }

        public HttpResponse<String> getBookInfo(String id)
                        throws IOException, InterruptedException {

                String url = catalogReplicas.nextUrl() + "/info/" + id;

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(url))
                                .timeout(REQUEST_TIMEOUT)
                                .GET()
                                .build();

                return send(request, url);
        }

        public HttpResponse<String> searchBooks(String topic)
                        throws IOException, InterruptedException {

                String encodedTopic = URLEncoder
                                .encode(topic, StandardCharsets.UTF_8)
                                .replace("+", "%20");

                String url = catalogReplicas.nextUrl() + "/search/" + encodedTopic;

                HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create(url))
                                .timeout(REQUEST_TIMEOUT)
                                .GET()
                                .build();

                return send(request, url);
        }

        // Sends the request and logs which replica answered
        private HttpResponse<String> send(HttpRequest request, String url)
                        throws IOException, InterruptedException {

                try {
                        HttpResponse<String> response = client.send(
                                        request,
                                        HttpResponse.BodyHandlers.ofString());

                        System.out.println("[Frontend] -> catalog: GET " + url
                                        + " => HTTP " + response.statusCode());

                        return response;

                } catch (IOException e) {
                        System.out.println("[Frontend] -> catalog: GET " + url
                                        + " => FAILED (replica unreachable)");
                        throw e;
                }
        }
}
