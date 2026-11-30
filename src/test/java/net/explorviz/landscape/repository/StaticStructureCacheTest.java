package net.explorviz.landscape.repository;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class StaticStructureCacheTest {

  private final StaticStructureCache cache = new StaticStructureCache(100);
  private final AtomicInteger loads = new AtomicInteger();

  /** Builds a response of the given size that tells which load it is from. */
  private Supplier<byte[]> response(final int size) {
    return () -> {
      final byte[] response = new byte[size];
      response[0] = (byte) loads.incrementAndGet();
      return response;
    };
  }

  @Test
  void keepsAResponseUntilItsLandscapeChanges() {
    final byte[] first = cache.get("token", "commit", response(10));

    assertSame(first, cache.get("token", "commit", response(10)));
    assertEquals(1, loads.get());

    cache.invalidate("token");

    assertEquals(2, cache.get("token", "commit", response(10))[0]);
  }

  @Test
  void keepsResponsesPerLandscapeAndRequest() {
    cache.get("token", List.of("c1"), response(10));
    cache.get("token", List.of("c2"), response(10));
    cache.get("other-token", List.of("c1"), response(10));
    assertEquals(3, loads.get());

    cache.invalidate("token");

    assertEquals(3, cache.get("other-token", List.of("c1"), response(10))[0]);
    assertEquals(4, cache.get("token", List.of("c1"), response(10))[0]);
    assertEquals(5, cache.get("token", List.of("c2"), response(10))[0]);
  }

  @Test
  void invalidatingAllDropsTheResponsesOfEveryLandscape() {
    cache.get("token", "commit", response(10));
    cache.get("other-token", "commit", response(10));

    cache.invalidateAll();

    assertEquals(3, cache.get("token", "commit", response(10))[0]);
    assertEquals(4, cache.get("other-token", "commit", response(10))[0]);
  }

  @Test
  void doesNotKeepAResponseBuiltWhileItsLandscapeChanged() {
    final byte[] built =
        cache.get(
            "token",
            "commit",
            () -> {
              // The change is committed while the response is being read from the database.
              cache.invalidate("token");
              return response(10).get();
            });

    assertEquals(1, built[0]);
    assertEquals(2, cache.get("token", "commit", response(10))[0]);
    // The response built after the change is kept.
    assertEquals(2, cache.get("token", "commit", response(10))[0]);
  }

  @Test
  void dropsTheResponsesNotAskedForTheLongestBeyondItsBound() {
    cache.get("token", "c1", response(40));
    cache.get("token", "c2", response(40));
    cache.get("token", "c1", response(40));
    assertEquals(2, loads.get());

    cache.get("token", "c3", response(40));

    assertEquals(1, cache.get("token", "c1", response(40))[0]);
    assertEquals(3, cache.get("token", "c3", response(40))[0]);
    assertEquals(4, cache.get("token", "c2", response(40))[0]);
  }

  @Test
  void doesNotKeepAResponseLargerThanItsBound() {
    cache.get("token", "small", response(10));

    cache.get("token", "large", response(101));

    assertEquals(3, cache.get("token", "large", response(101))[0]);
    assertEquals(1, cache.get("token", "small", response(10))[0]);
  }

  @Test
  void keepsNothingWithoutABound() {
    final StaticStructureCache disabled = new StaticStructureCache(0);

    disabled.get("token", "commit", response(10));

    assertEquals(2, disabled.get("token", "commit", response(10))[0]);
  }

  @Test
  void doesNotKeepAFailure() {
    assertThrows(
        IllegalStateException.class,
        () ->
            cache.get(
                "token",
                "commit",
                () -> {
                  throw new IllegalStateException("database unavailable");
                }));

    assertEquals(1, cache.get("token", "commit", response(10))[0]);
  }

  @Test
  void requestsArrivingWhileAResponseIsBuiltWaitForIt() throws Exception {
    final CountDownLatch building = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);

    final CompletableFuture<byte[]> first =
        CompletableFuture.supplyAsync(
            () ->
                cache.get(
                    "token",
                    "commit",
                    () -> {
                      building.countDown();
                      await(release);
                      return response(10).get();
                    }));
    building.await(5, TimeUnit.SECONDS);

    final CompletableFuture<byte[]> second =
        CompletableFuture.supplyAsync(() -> cache.get("token", "commit", response(10)));
    // Give the second request time to arrive; were it to build its own response, it would be done.
    Thread.sleep(100);
    release.countDown();

    assertArrayEquals(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
    assertEquals(1, loads.get());
  }

  private static void await(final CountDownLatch latch) {
    try {
      latch.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
