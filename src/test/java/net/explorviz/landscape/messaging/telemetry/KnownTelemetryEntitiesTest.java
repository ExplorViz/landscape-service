package net.explorviz.landscape.messaging.telemetry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.protobuf.ByteString;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class KnownTelemetryEntitiesTest {

  private static final String LANDSCAPE = "landscape";
  private static final ByteString ENTITY = ByteString.copyFromUtf8("entity");
  private static final ByteString OTHER_ENTITY = ByteString.copyFromUtf8("other entity");

  private final AtomicLong nanoTime = new AtomicLong();

  private KnownTelemetryEntities knownFor(final Duration timeToLive, final int maxEntities) {
    return new KnownTelemetryEntities(timeToLive, maxEntities, nanoTime::get);
  }

  @Test
  void entityIsUnknownOnlyOnceWithinTimeToLive() {
    final KnownTelemetryEntities known = knownFor(Duration.ofMinutes(1), 10);

    assertTrue(known.rememberIfUnknown(LANDSCAPE, ENTITY));
    assertFalse(known.rememberIfUnknown(LANDSCAPE, ENTITY));
    // Equal bytes are the same entity, whichever array holds them.
    assertFalse(known.rememberIfUnknown(LANDSCAPE, ByteString.copyFromUtf8("entity")));

    assertTrue(known.rememberIfUnknown(LANDSCAPE, OTHER_ENTITY));
    assertTrue(known.rememberIfUnknown("other landscape", ENTITY));
  }

  @Test
  void entityIsUnknownAgainAfterTimeToLive() {
    final KnownTelemetryEntities known = knownFor(Duration.ofMinutes(1), 10);
    known.rememberIfUnknown(LANDSCAPE, ENTITY);

    nanoTime.addAndGet(Duration.ofSeconds(59).toNanos());
    assertFalse(known.rememberIfUnknown(LANDSCAPE, ENTITY));

    nanoTime.addAndGet(Duration.ofSeconds(1).toNanos());
    assertTrue(known.rememberIfUnknown(LANDSCAPE, ENTITY));
    assertFalse(known.rememberIfUnknown(LANDSCAPE, ENTITY));
  }

  @Test
  void forgottenEntityIsUnknown() {
    final KnownTelemetryEntities known = knownFor(Duration.ofMinutes(1), 10);
    known.rememberIfUnknown(LANDSCAPE, ENTITY);
    known.rememberIfUnknown(LANDSCAPE, OTHER_ENTITY);

    known.forget(LANDSCAPE, ENTITY);

    assertTrue(known.rememberIfUnknown(LANDSCAPE, ENTITY));
    assertFalse(known.rememberIfUnknown(LANDSCAPE, OTHER_ENTITY));
  }

  @Test
  void forgettingLandscapeLeavesOtherLandscapes() {
    final KnownTelemetryEntities known = knownFor(Duration.ofMinutes(1), 10);
    known.rememberIfUnknown(LANDSCAPE, ENTITY);
    known.rememberIfUnknown("other landscape", ENTITY);

    known.forgetLandscape(LANDSCAPE);

    assertTrue(known.rememberIfUnknown(LANDSCAPE, ENTITY));
    assertFalse(known.rememberIfUnknown("other landscape", ENTITY));
  }

  @Test
  void nothingIsRememberedWithoutTimeToLive() {
    final KnownTelemetryEntities known = knownFor(Duration.ZERO, 10);

    assertTrue(known.rememberIfUnknown(LANDSCAPE, ENTITY));
    assertTrue(known.rememberIfUnknown(LANDSCAPE, ENTITY));
  }

  @Test
  void startsOverWhenFull() {
    final KnownTelemetryEntities known = knownFor(Duration.ofMinutes(1), 2);
    known.rememberIfUnknown(LANDSCAPE, ENTITY);
    known.rememberIfUnknown(LANDSCAPE, OTHER_ENTITY);

    // The third entity exceeds the bound, upon which all are dropped.
    assertTrue(known.rememberIfUnknown(LANDSCAPE, ByteString.copyFromUtf8("third")));

    assertTrue(known.rememberIfUnknown(LANDSCAPE, ENTITY));
  }
}
