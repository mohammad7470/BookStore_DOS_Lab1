package com.bookstore;

import java.util.HashMap;
import java.util.Map;

// In-memory cache of recent book lookups (GET /info/:id), kept inside the
// Frontend process. It stores the JSON answer of the catalog (id, title,
// topic, quantity and price) for each book id.
//
// Consistency (server push): the primary catalog sends an invalidate request
// before (and after) every write, and the item is removed from the cache.
//
// Race between a read and a write: a read that misses the cache may fetch the
// OLD value from a catalog replica, and an invalidation may arrive while that
// read is still on its way. To avoid putting the old value back into the
// cache, every book has a version number that grows on every invalidation.
// A read remembers the version before asking the catalog, and its answer is
// stored only if the version has not changed in the meantime.
//
// CACHE_ENABLED=false turns the cache off (used for the measurements).
public class BookCache {

    private final boolean enabled;

    private final Map<Integer, String> items = new HashMap<>();
    private final Map<Integer, Long> versions = new HashMap<>();

    public BookCache() {
        String value = System.getenv().getOrDefault("CACHE_ENABLED", "true").trim();
        this.enabled = !value.equalsIgnoreCase("false");
        System.out.println("[Frontend] cache " + (enabled ? "ENABLED" : "DISABLED"));
    }

    public boolean isEnabled() {
        return enabled;
    }

    // Returns the cached JSON of a book, or null on a cache miss
    public synchronized String get(int id) {
        return items.get(id);
    }

    // Version of a book's cache entry; read it before asking the catalog
    public synchronized long versionOf(int id) {
        return versions.getOrDefault(id, 0L);
    }

    // Stores the value only if no invalidation happened since versionOf(id)
    // was read. Returns true if the value was stored.
    public synchronized boolean putIfUnchanged(int id, String json, long version) {
        if (versionOf(id) != version) {
            return false;
        }
        items.put(id, json);
        return true;
    }

    // Removes a book from the cache. Returns true if it was cached.
    public synchronized boolean invalidate(int id) {
        versions.put(id, versionOf(id) + 1);
        return items.remove(id) != null;
    }

    public synchronized int size() {
        return items.size();
    }
}
