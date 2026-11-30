package net.explorviz.landscape.repository;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Keeps the responses to requests for the static structure of commits, as the bytes that are sent.
 *
 * <p>The structure of a commit of a large repository takes seconds to read from the database, to
 * map and to serialize, and it is requested whenever somebody opens the landscape, although it only
 * changes when the landscape is analyzed again or a city is renamed. A kept response is sent as it
 * is.
 *
 * <p>A response is only as good as the data of its landscape at the time it was built. Everything
 * that changes what a response is built from therefore has to call {@link #invalidate} for the
 * landscape (or {@link #invalidateAll}) <em>after</em> its change is committed. Each call starts a
 * new version of the landscape: responses of earlier versions are dropped, and one that is being
 * built while the call is made is still returned to those waiting for it, but not kept, since it
 * may or may not contain the change.
 *
 * <p>The invalidations only reach this instance. Running several instances of the service against
 * one database needs another way of telling them of each other's changes.
 *
 * <p>Memory is bounded by the configured number of bytes, beyond which the responses that were not
 * asked for the longest are dropped. A response that alone exceeds the bound is not kept.
 */
@ApplicationScoped
public class StaticStructureCache {

  private record Key(String landscapeTokenId, Object request) {}

  private record Entry(long version, byte[] response) {}

  private record Load(Key key, long version) {}

  private final long maxBytes;

  /** Ordered by access, the response that was not asked for the longest first. */
  private final Map<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);

  private long keptBytes;

  private final Map<Load, CompletableFuture<byte[]>> runningLoads = new ConcurrentHashMap<>();

  private final Map<String, AtomicLong> landscapeVersions = new ConcurrentHashMap<>();
  private final AtomicLong versionOfAll = new AtomicLong();

  /**
   * Creates the cache.
   *
   * @param maxBytes Number of bytes of responses to keep at most; nothing is kept if not positive
   */
  @Inject
  public StaticStructureCache(
      @ConfigProperty(
              name = "explorviz.landscape.static-structure-cache-max-bytes",
              defaultValue = "134217728")
          final long maxBytes) {
    this.maxBytes = maxBytes;
  }

  /**
   * The response to {@code request} for the landscape: the kept one if the landscape did not change
   * since it was built, otherwise the one {@code loader} builds, which is then kept. Requests that
   * arrive while the same response is being built wait for it instead of building it again.
   *
   * @param landscapeTokenId The landscape whose data the response is built from
   * @param request Identifies the response within the landscape by {@code equals}; must not change
   * @param loader Builds the response from the current data of the landscape
   */
  public byte[] get(
      final String landscapeTokenId, final Object request, final Supplier<byte[]> loader) {
    if (maxBytes <= 0) {
      return loader.get();
    }

    final Key key = new Key(landscapeTokenId, request);
    final long version = version(landscapeTokenId);

    final byte[] kept = lookup(key, version);
    if (kept != null) {
      return kept;
    }

    final Load load = new Load(key, version);
    final CompletableFuture<byte[]> ownLoad = new CompletableFuture<>();
    final CompletableFuture<byte[]> runningLoad = runningLoads.putIfAbsent(load, ownLoad);
    if (runningLoad != null) {
      return await(runningLoad);
    }

    try {
      final byte[] response = loader.get();
      keep(key, version, response);
      ownLoad.complete(response);
      return response;
    } catch (RuntimeException | Error e) {
      ownLoad.completeExceptionally(e);
      throw e;
    } finally {
      runningLoads.remove(load, ownLoad);
    }
  }

  /** Drops the responses of the landscape. To be called after its data changed. */
  public void invalidate(final String landscapeTokenId) {
    landscapeVersions.computeIfAbsent(landscapeTokenId, id -> new AtomicLong()).incrementAndGet();
    synchronized (entries) {
      entries
          .entrySet()
          .removeIf(
              entry -> {
                if (!entry.getKey().landscapeTokenId().equals(landscapeTokenId)) {
                  return false;
                }
                keptBytes -= entry.getValue().response().length;
                return true;
              });
    }
  }

  /** Drops all responses. To be called after the data of unknown landscapes changed. */
  public void invalidateAll() {
    versionOfAll.incrementAndGet();
    synchronized (entries) {
      entries.clear();
      keptBytes = 0;
    }
  }

  /** Grows with every invalidation that concerns the landscape. */
  private long version(final String landscapeTokenId) {
    final AtomicLong landscapeVersion = landscapeVersions.get(landscapeTokenId);
    return versionOfAll.get() + (landscapeVersion == null ? 0 : landscapeVersion.get());
  }

  private byte[] lookup(final Key key, final long version) {
    synchronized (entries) {
      final Entry entry = entries.get(key);
      return entry != null && entry.version() == version ? entry.response() : null;
    }
  }

  private void keep(final Key key, final long version, final byte[] response) {
    if (response.length > maxBytes) {
      return;
    }
    synchronized (entries) {
      // Checked under the lock that invalidations drop the entries under, so a response of an
      // earlier version cannot be added after them.
      if (version != version(key.landscapeTokenId())) {
        return;
      }
      final Entry replaced = entries.put(key, new Entry(version, response));
      keptBytes += response.length - (replaced == null ? 0 : replaced.response().length);

      final var eldestFirst = entries.entrySet().iterator();
      while (keptBytes > maxBytes && eldestFirst.hasNext()) {
        keptBytes -= eldestFirst.next().getValue().response().length;
        eldestFirst.remove();
      }
    }
  }

  private static byte[] await(final CompletableFuture<byte[]> load) {
    try {
      return load.join();
    } catch (CompletionException e) {
      if (e.getCause() instanceof RuntimeException cause) {
        throw cause;
      }
      if (e.getCause() instanceof Error cause) {
        throw cause;
      }
      throw e;
    }
  }
}
