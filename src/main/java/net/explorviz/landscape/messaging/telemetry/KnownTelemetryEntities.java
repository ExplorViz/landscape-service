package net.explorviz.landscape.messaging.telemetry;

import com.google.protobuf.ByteString;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Remembers which telemetry entities were written to the database a moment ago.
 *
 * <p>An entity is sent for the telemetry that describes it, not once: a function that is called a
 * thousand times arrives a thousand times, each time with the same bytes. Writing it again changes
 * nothing, but costs a transaction and makes the static structure of the landscape be built anew.
 * An entity that is remembered here can therefore be skipped.
 *
 * <p>An entity is only remembered for a limited time, after which it is written once more. This
 * covers the changes this class is not told of, such as a commit that is analyzed after its
 * telemetry has arrived and to which the entity then has to be attached. Deleting a landscape must
 * be followed by {@link #forgetLandscape}.
 */
@ApplicationScoped
public class KnownTelemetryEntities {

  private final long timeToLiveNanos;
  private final int maxEntities;
  private final LongSupplier nanoTime;

  /** For each landscape, the entities and the time until which they are remembered. */
  private final Map<String, Map<ByteString, Long>> expiryByLandscape = new ConcurrentHashMap<>();

  private final AtomicInteger size = new AtomicInteger();

  /**
   * Creates the memory.
   *
   * @param timeToLive Time for which an entity is remembered; nothing is remembered if not positive
   * @param maxEntities Number of entities to remember at most
   */
  @Inject
  public KnownTelemetryEntities(
      @ConfigProperty(
              name = "explorviz.landscape.known-telemetry-entities-ttl",
              defaultValue = "PT1M")
          final Duration timeToLive,
      @ConfigProperty(
              name = "explorviz.landscape.known-telemetry-entities-max",
              defaultValue = "100000")
          final int maxEntities) {
    this(timeToLive, maxEntities, System::nanoTime);
  }

  KnownTelemetryEntities(
      final Duration timeToLive, final int maxEntities, final LongSupplier nanoTime) {
    this.timeToLiveNanos = timeToLive.toNanos();
    this.maxEntities = maxEntities;
    this.nanoTime = nanoTime;
  }

  /**
   * Remembers the entity, unless it is remembered already.
   *
   * <p>To be called <em>before</em> the entity is written, and followed by {@link #forget} if
   * writing fails. In this order, an entity written while its landscape is being deleted is never
   * remembered without being in the database.
   *
   * @return Whether the entity was not remembered before and therefore has to be written
   */
  public boolean rememberIfUnknown(final String landscapeTokenId, final ByteString entity) {
    if (timeToLiveNanos <= 0) {
      return true;
    }

    final long now = nanoTime.getAsLong();
    final boolean[] unknown = {false};
    final boolean[] added = {false};

    expiryByLandscape
        .computeIfAbsent(landscapeTokenId, id -> new ConcurrentHashMap<>())
        .compute(
            entity,
            (key, expiry) -> {
              if (expiry != null && now - expiry < 0) {
                return expiry;
              }
              unknown[0] = true;
              added[0] = expiry == null;
              return now + timeToLiveNanos;
            });

    if (added[0] && size.incrementAndGet() > maxEntities) {
      // Writing an entity too often is harmless, so start over instead of tracking the oldest.
      clear();
    }
    return unknown[0];
  }

  /** Makes the entity unknown again. */
  public void forget(final String landscapeTokenId, final ByteString entity) {
    final Map<ByteString, Long> entities = expiryByLandscape.get(landscapeTokenId);
    if (entities != null && entities.remove(entity) != null) {
      size.decrementAndGet();
    }
  }

  /** Makes all entities of the landscape unknown. To be called after its data was deleted. */
  public void forgetLandscape(final String landscapeTokenId) {
    final Map<ByteString, Long> entities = expiryByLandscape.remove(landscapeTokenId);
    if (entities != null) {
      size.addAndGet(-entities.size());
    }
  }

  /** Makes all entities unknown. */
  public void clear() {
    expiryByLandscape.clear();
    size.set(0);
  }
}
