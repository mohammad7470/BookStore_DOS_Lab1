package com.bookstore;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

// Simple round-robin load balancing: every request goes to the next replica
// in the list (1, 2, 1, 2, ...). There is no failover: if the chosen replica
// is down, that request fails.
public class RoundRobin {

    private final List<String> urls = new ArrayList<>();

    // Shared by all request threads, so it must be atomic
    private final AtomicInteger next = new AtomicInteger(0);

    // listEnv: comma-separated list (e.g. CATALOG_URLS);
    // singleEnv: old single address from Lab 1 (e.g. CATALOG_URL), used if the
    // list is not set; defaultUrl: used if neither is set
    public RoundRobin(String listEnv, String singleEnv, String defaultUrl) {

        String value = System.getenv(listEnv);

        if (value == null || value.isBlank()) {
            value = System.getenv().getOrDefault(singleEnv, defaultUrl);
        }

        for (String url : value.split(",")) {
            if (!url.isBlank()) {
                urls.add(url.trim());
            }
        }

        if (urls.isEmpty()) {
            urls.add(defaultUrl);
        }
    }

    // Returns the replica whose turn it is
    public String nextUrl() {
        int index = Math.floorMod(next.getAndIncrement(), urls.size());
        return urls.get(index);
    }

    public List<String> getUrls() {
        return urls;
    }
}
