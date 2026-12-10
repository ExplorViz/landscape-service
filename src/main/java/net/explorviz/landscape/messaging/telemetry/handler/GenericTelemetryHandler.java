package net.explorviz.landscape.messaging.telemetry.handler;

import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.Serializable;
import java.util.Map;
import net.explorviz.landscape.proto.GenericEntityDescriptor;
import net.explorviz.landscape.proto.TelemetryEntity;
import org.neo4j.ogm.session.Session;

/**
 * Receives entities extracted from telemetry data that cannot be classified more precisely than by
 * their service name and writes the corresponding nodes to the graph.
 */
@ApplicationScoped
public final class GenericTelemetryHandler implements TelemetryHandler {

  @Inject Tracer tracer;

  @Override
  @WithSpan
  public boolean saveEntity(final Session session, final TelemetryEntity entity) {
    if (!entity.hasGenericEntityDescriptor()) {
      throw new IllegalArgumentException("Generic descriptor is required");
    }

    final GenericEntityDescriptor descriptor = entity.getGenericEntityDescriptor();

    if (entity.hasGitCommitHash() && !entity.getGitCommitHash().isEmpty()) {
      final TelemetryWrite forCommit = ensureEntityPathForCommit(session, entity, descriptor);
      if (forCommit.found()) {
        return forCommit.changed();
      }
      Log.debugf(
          "Could not create generic entity for commit %s, creating runtime entity instead",
          entity.getGitCommitHash());
    }

    final TelemetryWrite write = ensureEntityPath(session, entity, descriptor);
    if (!write.found()) {
      Log.errorf("Failed to create generic entity");
    }
    return write.changed();
  }

  /**
   * Ensures that a path from a landscape node to the specified generic entity node exists, where
   * the entity should be the runtime version of that entity, meaning it should not be contained in
   * any commit. All missing nodes along the path are created. For the endpoint, a telemetry key is
   * set regardless of whether the node previously existed.
   */
  private TelemetryWrite ensureEntityPath(
      final Session session,
      final TelemetryEntity entity,
      final GenericEntityDescriptor descriptor) {

    final String query =
        """
        MERGE (l:Landscape {tokenId: $tokenId})
        MERGE (l)-[:CONTAINS]->(app:Application {name: $serviceName})
        MERGE (app)-[:CONTAINS]->(sc:Scope {name: $scopeName})
        CALL (sc) {
          MATCH (sc) WHERE NOT EXISTS {
            MATCH (sc)-[:CONTAINS]->(e:GenericTelemetryEntity {name: $name})
            WHERE NOT (:Commit)-[:CONTAINS]->(e)
          }
          // Only executed if previous match was successful
          CREATE (sc)-[:CONTAINS]->(e:GenericTelemetryEntity {name: $name})
        }
        MATCH (sc)-[:CONTAINS]->(e:GenericTelemetryEntity {name: $name})
        WHERE NOT (:Commit)-[:CONTAINS]->(e)

        FOREACH (ignored IN CASE WHEN e.telemetryKey = $telemetryKey THEN [] ELSE [1] END |
          SET e.telemetryKey = $telemetryKey)

        RETURN e;
        """;

    final Map<String, Serializable> params =
        Map.of(
            "tokenId", entity.getLandscapeTokenId(),
            "commitHash", entity.getGitCommitHash(),
            "serviceName", descriptor.getServiceName(),
            "scopeName", entity.getInstrumentationScope(),
            "name", descriptor.getName(),
            "telemetryKey", descriptor.getTelemetryKey());

    return TelemetryWrite.run(session, tracer, "MERGE", query, params);
  }

  /**
   * Ensures that a path from a landscape node to the specified generic entity node exists, where
   * the entity node should be tied to a specific commit. For this to be successful, the landscape
   * node must already exist and contain a commit node with the specified hash via some repository.
   * All remaining missing nodes along the path are created. For the entity node, a telemetry key is
   * set regardless of whether the node previously existed.
   */
  private TelemetryWrite ensureEntityPathForCommit(
      final Session session,
      final TelemetryEntity entity,
      final GenericEntityDescriptor descriptor) {

    final String query =
        """
        MATCH (l:Landscape {tokenId: $tokenId})
        MATCH (l)-[:CONTAINS]->(:Repository)-[:CONTAINS]->(commit:Commit {hash: $commitHash})

        MERGE (l)-[:CONTAINS]->(app:Application {name: $serviceName})
        MERGE (app)-[:CONTAINS]->(sc:Scope {name: $scopeName})
        MERGE (sc)-[:CONTAINS]->(e:GenericTelemetryEntity {name: $name})<-[:CONTAINS]-(commit)

        FOREACH (ignored IN CASE WHEN e.telemetryKey = $telemetryKey THEN [] ELSE [1] END |
          SET e.telemetryKey = $telemetryKey)

        RETURN e;
        """;

    final Map<String, Serializable> params =
        Map.of(
            "tokenId", entity.getLandscapeTokenId(),
            "commitHash", entity.getGitCommitHash(),
            "serviceName", descriptor.getServiceName(),
            "scopeName", entity.getInstrumentationScope(),
            "name", descriptor.getName(),
            "telemetryKey", descriptor.getTelemetryKey());

    return TelemetryWrite.run(session, tracer, "MERGE", query, params);
  }
}
