package net.explorviz.landscape.messaging.telemetry.handler;

import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.Serializable;
import java.util.Map;
import net.explorviz.landscape.ogm.rpc.RpcClient;
import net.explorviz.landscape.proto.RpcClientDescriptor;
import net.explorviz.landscape.proto.TelemetryEntity;
import org.neo4j.ogm.session.Session;

/**
 * Receives entities extracted from telemetry data that describe client-side remote procedure calls
 * and writes the corresponding nodes to the graph.
 */
@ApplicationScoped
public final class RpcClientTelemetryHandler implements TelemetryHandler {

  @Inject Tracer tracer;

  @Override
  @WithSpan
  public boolean saveEntity(final Session session, final TelemetryEntity entity) {
    if (!entity.hasRpcClientDescriptor()) {
      throw new IllegalArgumentException("RPC client descriptor is required");
    }

    final RpcClientDescriptor descriptor = entity.getRpcClientDescriptor();

    if (entity.hasGitCommitHash() && !entity.getGitCommitHash().isEmpty()) {
      final TelemetryWrite forCommit = ensureClientPathForCommit(session, entity, descriptor);
      if (forCommit.found()) {
        return forCommit.changed();
      }
      Log.debugf(
          "Could not create RPC entity for commit %s, creating runtime entity instead",
          entity.getGitCommitHash());
    }

    final TelemetryWrite write = ensureClientPath(session, entity, descriptor);
    if (!write.found()) {
      Log.errorf("Failed to create runtime RPC entity");
    }
    return write.changed();
  }

  /**
   * Ensures that a path from a landscape node to the specified RPC client node exists, where the
   * client should be the runtime version of that client, meaning it should not be contained in any
   * commit. All missing nodes along the path are created. For the client node, a telemetry key is
   * set regardless of whether it previously existed.
   */
  private TelemetryWrite ensureClientPath(
      final Session session, final TelemetryEntity entity, final RpcClientDescriptor descriptor) {

    final String query =
        """
        MERGE (l:Landscape {tokenId: $tokenId})
        MERGE (l)-[:CONTAINS]->(a:Application {name: $appName})
        MERGE (a)-[:CONTAINS]->(sc:Scope {name: $scopeName})

        OPTIONAL CALL (sc) {
          WITH sc
          WHERE $systemName <> ""
          MERGE (sc)-[:CONTAINS]->(sys:RPCSystem {name: $systemName})
          RETURN sys
        }

        WITH coalesce(sys, sc) AS parent

        OPTIONAL CALL (parent) {
          MATCH (parent) WHERE NOT EXISTS {
            MATCH (parent)-[:CONTAINS]->(c:RPCClient {name: $name})
            WHERE NOT (:Commit)-[:CONTAINS]->(c)
          }
          // Only executed if previous match was successful
          CREATE (parent)-[:CONTAINS]->(:RPCClient {name: $name})
        }
        MATCH (parent)-[:CONTAINS]->(c:RPCClient {name: $name})
        WHERE NOT (:Commit)-[:CONTAINS]->(c)

        FOREACH (ignored IN CASE WHEN c.telemetryKey = $telemetryKey THEN [] ELSE [1] END |
          SET c.telemetryKey = $telemetryKey)

        RETURN c;
        """;

    final Map<String, Serializable> params =
        Map.of(
            "tokenId", entity.getLandscapeTokenId(),
            "appName", descriptor.getApplicationName(),
            "scopeName", entity.getInstrumentationScope(),
            "systemName", descriptor.getSystemName(),
            "name", RpcClient.DISPLAY_NAME,
            "telemetryKey", descriptor.getTelemetryKey());

    return TelemetryWrite.run(session, tracer, "MERGE", query, params);
  }

  /**
   * Ensures that a path from a landscape node to the specified RPC client node exists, where the
   * client should be tied to a specific commit. For this to be successful, the landscape node must
   * already exist and contain a commit node with the specified hash via some repository. All
   * remaining missing nodes along the path are created. For the client node, a telemetry key is set
   * regardless of whether it previously existed.
   */
  private TelemetryWrite ensureClientPathForCommit(
      final Session session, final TelemetryEntity entity, final RpcClientDescriptor descriptor) {

    final String query =
        """
        MATCH (l:Landscape {tokenId: $tokenId})
        MATCH (l)-[:CONTAINS]->(:Repository)-[:CONTAINS]->(commit:Commit {hash: $commitHash})

        MERGE (l)-[:CONTAINS]->(a:Application {name: $appName})
        MERGE (a)-[:CONTAINS]->(sc:Scope {name: $scopeName})

        OPTIONAL CALL (sc) {
          WITH sc
          WHERE $systemName <> ""
          MERGE (sc)-[:CONTAINS]->(sys:RPCSystem {name: $systemName})
          RETURN sys
        }

        WITH commit, coalesce(sys, sc) AS parent
        MERGE (parent)-[:CONTAINS]->(c:RPCClient {name: $name})<-[:CONTAINS]-(commit)
        FOREACH (ignored IN CASE WHEN c.telemetryKey = $telemetryKey THEN [] ELSE [1] END |
          SET c.telemetryKey = $telemetryKey)

        RETURN c;
        """;

    final Map<String, Serializable> params =
        Map.of(
            "tokenId", entity.getLandscapeTokenId(),
            "commitHash", entity.getGitCommitHash(),
            "appName", descriptor.getApplicationName(),
            "scopeName", entity.getInstrumentationScope(),
            "systemName", descriptor.getSystemName(),
            "name", RpcClient.DISPLAY_NAME,
            "telemetryKey", descriptor.getTelemetryKey());

    return TelemetryWrite.run(session, tracer, "MERGE", query, params);
  }
}
