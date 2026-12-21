package net.explorviz.landscape.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.arc.Arc;
import java.util.List;
import java.util.Map;
import net.explorviz.landscape.messaging.telemetry.KnownTelemetryEntities;
import net.explorviz.landscape.repository.CommitFileRevisionCache;
import net.explorviz.landscape.repository.DirectoryIdCache;
import net.explorviz.landscape.repository.FileRevisionIdCache;
import net.explorviz.landscape.repository.FilteredCommitMetricsService;
import net.explorviz.landscape.repository.PendingMetricsCommitTracker;
import net.explorviz.landscape.repository.StaticStructureCache;
import org.neo4j.ogm.model.Result;
import org.neo4j.ogm.session.Session;

public class TestUtils {

  private static final List<String> SCHEMA_STATEMENTS =
      List.of(
          "CREATE CONSTRAINT landscape_token_id IF NOT EXISTS FOR (l:Landscape) REQUIRE l.tokenId"
              + " IS UNIQUE",
          "CREATE INDEX directory_name IF NOT EXISTS FOR (d:Directory) ON (d.name)",
          "CREATE INDEX file_revision_hash_name IF NOT EXISTS FOR (f:FileRevision) ON (f.hash,"
              + " f.name)",
          "CREATE INDEX file_revision_repo_file_path_hash IF NOT EXISTS FOR (f:FileRevision) ON"
              + " (f.repoName, f.filePath, f.hash)",
          "CREATE INDEX file_revision_lookup_key IF NOT EXISTS FOR (f:FileRevision) ON"
              + " (f.lookupKey)",
          "CREATE INDEX function_name IF NOT EXISTS FOR (f:Function) ON (f.name)",
          "CREATE INDEX clazz_name IF NOT EXISTS FOR (c:Clazz) ON (c.name)",
          "CREATE INDEX commit_hash IF NOT EXISTS FOR (c:Commit) ON (c.hash)");

  private TestUtils() {}

  /**
   * Clears all graph data and reapplies the schema indexes used in production. Uses batched deletes
   * so cleanup remains feasible even when a large development database is accidentally targeted.
   */
  public static void resetDatabase(final Session session) {
    clearDatabase(session);
    ensureSchema(session);
    clearFileRevisionIdCache();
  }

  private static void clearFileRevisionIdCache() {
    final var container = Arc.container();
    if (container != null && container.isRunning()) {
      final var cache = container.instance(FileRevisionIdCache.class);
      if (cache.isAvailable()) {
        cache.get().clear();
      }
      final var commitCache = container.instance(CommitFileRevisionCache.class);
      if (commitCache.isAvailable()) {
        commitCache.get().clear();
      }
      final var directoryCache = container.instance(DirectoryIdCache.class);
      if (directoryCache.isAvailable()) {
        directoryCache.get().clear();
      }
      final var commitTracker = container.instance(PendingMetricsCommitTracker.class);
      if (commitTracker.isAvailable()) {
        commitTracker.get().clear();
      }
      final var structureCache = container.instance(StaticStructureCache.class);
      if (structureCache.isAvailable()) {
        structureCache.get().invalidateAll();
      }
      final var filteredMetrics = container.instance(FilteredCommitMetricsService.class);
      if (filteredMetrics.isAvailable()) {
        filteredMetrics.get().invalidateAll();
      }
      final var knownEntities = container.instance(KnownTelemetryEntities.class);
      if (knownEntities.isAvailable()) {
        knownEntities.get().clear();
      }
    }
  }

  public static void clearDatabase(final Session session) {
    final int batchSize = 10_000;
    while (true) {
      final Result result =
          session.query(
              """
              MATCH (n)
              WITH n LIMIT $batchSize
              DETACH DELETE n
              RETURN count(*) AS deleted
              """,
              Map.of("batchSize", batchSize));
      final long deleted =
          ((Number) result.queryResults().iterator().next().get("deleted")).longValue();
      if (deleted == 0) {
        break;
      }
    }
    session.clear();
  }

  public static void ensureSchema(final Session session) {
    SCHEMA_STATEMENTS.forEach(statement -> session.query(statement, Map.of()));
  }

  public static void createLandscape(final Session session, final String landscapeTokenId) {
    session.query("MERGE (l:Landscape {tokenId: $tokenId})", Map.of("tokenId", landscapeTokenId));
  }

  public static Map<String, Object> getNodeCountMap(Session session) {
    Result result =
        session.query(
            """
            RETURN
              COUNT {(:Landscape)} AS landscapes,
              COUNT {(:Repository)} AS repositories,
              COUNT {(:Branch)} AS branches,
              COUNT {(:Commit)} AS commits,
              COUNT {(:Tag)} AS tags,
              COUNT {(:Application)} AS applications,
              COUNT {(:Scope)} AS scopes,
              COUNT {(:Directory)} AS directories,
              COUNT {(:FileRevision)} AS files,
              COUNT {(:Clazz)} AS classes,
              COUNT {(:Field)} AS fields,
              COUNT {(:Function)} AS functions,
              COUNT {(:Parameter)} AS parameters;
            """,
            Map.of());

    return result.queryResults().iterator().next();
  }

  public static void assertNodeCounts(Session session, Map<String, Long> expected) {
    Map<String, Object> actual = getNodeCountMap(session);
    for (NodeCountType type : NodeCountType.values()) {
      String key = type.key();

      long expectedValue = expected.getOrDefault(key, 0L);
      long actualValue = (Long) actual.getOrDefault(key, 0L);

      assertEquals(expectedValue, actualValue, "Mismatch for type: " + key);
    }
  }
}
