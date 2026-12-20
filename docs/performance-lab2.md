# Performance Results - Part 2 (Lab 2)

The measurements were taken with `tests/measure-lab2.ps1` from the host
machine. Every measurement was repeated 50 times. The script turns the cache
(`CACHE_ENABLED`) and the invalidation (`INVALIDATE_ENABLED`) on and off by
re-creating the frontend and catalog containers. All the services and the client
ran on one computer, so the times are mostly processing time, not network delay.
Raw data: [measurements-lab2.csv](measurements-lab2.csv).

## Results (times in milliseconds)

| Experiment | Request | Mode | N | Avg | Min | Max |
| --- | --- | --- | --- | --- | --- | --- |
| 1. Response time | info | cache OFF | 50 | 10.72 | 7.41 | 17.21 |
| 1. Response time | info | cache ON | 50 | 1.47 | 0.97 | 2.10 |
| 1. Response time | purchase | cache OFF | 50 | 108.95 | 89.51 | 159.28 |
| 1. Response time | purchase | cache ON | 50 | 119.65 | 92.34 | 253.52 |
| 2. Write latency | update | invalidate OFF | 50 | 25.54 | 20.75 | 75.74 |
| 2. Write latency | update | invalidate ON | 50 | 29.92 | 22.41 | 88.47 |
| 3. After invalidation | info | cache MISS | 50 | 9.11 | 7.40 | 17.91 |
| 3. After invalidation | info | cache HIT | 50 | 1.09 | 0.87 | 1.57 |

## 1. Response time with and without the cache

![Response time with and without the cache](img/lab2-cache-response-time.png)

With the cache, an `info` request went down from 10.72 ms to 1.47 ms (about 7
times faster), because a hit is answered by the frontend without going to a
catalog replica. Purchases are writes and never use the cache, so they did not
get faster (108.95 ms vs 119.65 ms). The small increase comes from the two
invalidation calls per stock change and from the large variation of purchase
times.

## 2. Overhead of cache consistency

![Write latency with and without invalidation](img/lab2-invalidation-overhead.png)

A catalog write took 25.54 ms without invalidation and 29.92 ms with it, so
keeping the cache consistent costs about 4.4 ms per write (about 17%): the two
REST calls from the catalog primary to the frontend.

## 3. Latency of a request that sees a cache miss

![Cache miss after an invalidation vs cache hit](img/lab2-cache-miss-vs-hit.png)

The first read after an invalidation is a miss and took 9.11 ms, about the same
as a read with the cache off. The next read was a hit and took 1.09 ms. So a
write makes only the next read of that book slow.

## Conclusion

The cache helps a lot when the same books are read many times. Its cost is a
few milliseconds on every write and one slower read after each write.
