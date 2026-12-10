package net.explorviz.landscape.messaging.telemetry;

import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.explorviz.landscape.messaging.service.LandscapeDeletionService;
import net.explorviz.landscape.proto.HttpClientDescriptor;
import net.explorviz.landscape.proto.TelemetryEntity;
import net.explorviz.landscape.repository.StaticStructureCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

/** Tests that entities which were written a moment ago are not written again. */
@QuarkusTest
class TelemetryConsumerKnownEntitiesTest {

  private static final String TOKEN = "known-entities";

  @Inject TelemetryConsumer telemetryConsumer;

  @Inject LandscapeDeletionService landscapeDeletionService;

  @Inject SessionFactory sessionFactory;

  @Inject KnownTelemetryEntities knownEntities;

  @Inject StaticStructureCache staticStructureCache;

  private Session session;

  @BeforeEach
  void setUp() {
    session = sessionFactory.openSession();
    // Also makes all entities unknown.
    resetDatabase(session);
  }

  @Test
  void repeatedEntityIsNotWrittenAgain() {
    telemetryConsumer.consume(httpClientEntity("frontend"));
    assertTrue(applicationExists("frontend"));

    // Remove the data without the service knowing, to observe whether it is written again.
    session.query("MATCH (n) DETACH DELETE n", Map.of());

    telemetryConsumer.consume(httpClientEntity("frontend"));
    assertFalse(applicationExists("frontend"));

    telemetryConsumer.consume(httpClientEntity("other"));
    assertTrue(applicationExists("other"));
  }

  @Test
  void entityIsWrittenAgainAfterItsLandscapeWasDeleted() {
    telemetryConsumer.consume(httpClientEntity("frontend"));

    landscapeDeletionService.deleteLandscapeData(TOKEN);
    assertFalse(applicationExists("frontend"));

    telemetryConsumer.consume(httpClientEntity("frontend"));
    assertTrue(applicationExists("frontend"));
  }

  @Test
  void entityWrittenAgainWithoutChangeKeepsTheStaticStructure() {
    final AtomicInteger loads = new AtomicInteger();
    telemetryConsumer.consume(httpClientEntity("frontend"));
    loadStaticStructure(loads);

    // As if the time for which the entity is remembered had passed: it is written again.
    knownEntities.clear();
    telemetryConsumer.consume(httpClientEntity("frontend"));
    loadStaticStructure(loads);
    assertEquals(1, loads.get());

    telemetryConsumer.consume(httpClientEntity("other"));
    loadStaticStructure(loads);
    assertEquals(2, loads.get());
  }

  private void loadStaticStructure(final AtomicInteger loads) {
    staticStructureCache.get(
        TOKEN,
        "request",
        () -> {
          loads.incrementAndGet();
          return new byte[] {1};
        });
  }

  private static byte[] httpClientEntity(final String applicationName) {
    return TelemetryEntity.newBuilder()
        .setLandscapeTokenId(TOKEN)
        .setInstrumentationScope("scope")
        .setHttpClientDescriptor(
            HttpClientDescriptor.newBuilder()
                .setApplicationName(applicationName)
                .setTelemetryKey("key"))
        .build()
        .toByteArray();
  }

  private boolean applicationExists(final String applicationName) {
    session.clear();
    return Boolean.TRUE.equals(
        session.queryForObject(
            Boolean.class,
            """
            RETURN EXISTS {
              MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Application {name: $name})
                -[:CONTAINS]->(:Scope)-[:CONTAINS]->(:HTTPClient)
            } AS exists
            """,
            Map.of("tokenId", TOKEN, "name", applicationName)));
  }
}
