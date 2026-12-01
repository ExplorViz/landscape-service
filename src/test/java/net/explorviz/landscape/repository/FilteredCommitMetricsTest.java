package net.explorviz.landscape.repository;

import static io.restassured.RestAssured.given;
import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.explorviz.landscape.api.v3.model.FilteredCommitMetricsDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

@QuarkusTest
class FilteredCommitMetricsTest {

  private static final String TOKEN = "filtered-metrics-test";
  private static final String REPO = "repo";
  private static final double DELTA = 1e-9;

  @Inject SessionFactory sessionFactory;
  @Inject CommitMetricsAccumulator accumulator;
  @Inject FilteredCommitMetricsService service;

  private Session session;

  /**
   * The application's root is the directory {@code app} of the repository, so the paths the filter
   * tests ({@code A.java}, {@code pkg/B.java}) differ from the paths in the repository. {@code
   * docs/README.md} lies outside of the application.
   *
   * <pre>
   * c1: A(a1) B(b1) D1 D2 D3 README
   * c2: A(a1) B(b2) D1 D2 D3 C            (first parent c1)
   * c3: A(a2) B(b2) D1 D2 D3 C            (first parent c2)
   * c4: A(a1) B(b2) D1 D2 D3              (first parent c2, other branch)
   * </pre>
   */
  @BeforeEach
  void setUp() {
    session = sessionFactory.openSession();
    resetDatabase(session);
    session.query(
        """
        CREATE (l:Landscape {tokenId: $token})
        CREATE (l)-[:CONTAINS]->(r:Repository {name: 'repo'})
        CREATE (r)-[:HAS_ROOT]->(root:Directory {name: 'repo'})
        CREATE (root)-[:CONTAINS]->(app:Directory {name: 'app'})
        CREATE (l)-[:CONTAINS]->(:Application {name: 'app'})-[:HAS_ROOT]->(app)
        CREATE (app)-[:CONTAINS]->(pkg:Directory {name: 'pkg'})
        CREATE (pkg)-[:CONTAINS]->(sub:Directory {name: 'sub'})
        CREATE (root)-[:CONTAINS]->(docs:Directory {name: 'docs'})

        CREATE (app)-[:CONTAINS]->(a1:FileRevision {name: 'A.java', filePath: 'app/A.java',
          hash: 'a1', repoName: 'repo', hasFileData: true, `metrics.size`: 10.0,
          `metrics.loc`: 100.0})
        CREATE (app)-[:CONTAINS]->(a2:FileRevision {name: 'A.java', filePath: 'app/A.java',
          hash: 'a2', repoName: 'repo', hasFileData: true, `metrics.size`: 12.0,
          `metrics.loc`: 120.0})
        CREATE (pkg)-[:CONTAINS]->(b1:FileRevision {name: 'B.java', filePath: 'app/pkg/B.java',
          hash: 'b1', repoName: 'repo', hasFileData: true, `metrics.size`: 20.0})
        CREATE (pkg)-[:CONTAINS]->(b2:FileRevision {name: 'B.java', filePath: 'app/pkg/B.java',
          hash: 'b2', repoName: 'repo', hasFileData: true, `metrics.size`: 25.0})
        CREATE (sub)-[:CONTAINS]->(c:FileRevision {name: 'C.java', filePath: 'app/pkg/sub/C.java',
          hash: 'c', repoName: 'repo', hasFileData: true, `metrics.size`: 5.0})
        CREATE (pkg)-[:CONTAINS]->(d1:FileRevision {name: 'D1.java', filePath: 'app/pkg/D1.java',
          hash: 'd1', repoName: 'repo', hasFileData: true, `metrics.size`: 1.0})
        CREATE (pkg)-[:CONTAINS]->(d2:FileRevision {name: 'D2.java', filePath: 'app/pkg/D2.java',
          hash: 'd2', repoName: 'repo', hasFileData: true, `metrics.size`: 2.0})
        CREATE (pkg)-[:CONTAINS]->(d3:FileRevision {name: 'D3.java', filePath: 'app/pkg/D3.java',
          hash: 'd3', repoName: 'repo', hasFileData: true, `metrics.size`: 3.0})
        CREATE (docs)-[:CONTAINS]->(readme:FileRevision {name: 'README.md',
          filePath: 'docs/README.md', hash: 'r', repoName: 'repo', hasFileData: true,
          `metrics.size`: 7.0})

        CREATE (main:Branch {name: 'main'}), (side:Branch {name: 'side'})
        CREATE (r)-[:CONTAINS]->(main), (r)-[:CONTAINS]->(side)
        CREATE (r)-[:CONTAINS]->(c1:Commit {hash: 'c1', commitDate: 1000})-[:BELONGS_TO]->(main)
        CREATE (r)-[:CONTAINS]->(c2:Commit {hash: 'c2', commitDate: 2000})-[:BELONGS_TO]->(main)
        CREATE (r)-[:CONTAINS]->(c3:Commit {hash: 'c3', commitDate: 3000})-[:BELONGS_TO]->(main)
        CREATE (r)-[:CONTAINS]->(c4:Commit {hash: 'c4', commitDate: 4000})-[:BELONGS_TO]->(side)
        CREATE (c2)-[:HAS_FIRST_PARENT]->(c1), (c3)-[:HAS_FIRST_PARENT]->(c2),
          (c4)-[:HAS_FIRST_PARENT]->(c2)

        FOREACH (f IN [a1, b1, d1, d2, d3, readme] | CREATE (c1)-[:CONTAINS]->(f))
        FOREACH (f IN [a1, b2, d1, d2, d3, c] | CREATE (c2)-[:CONTAINS]->(f))
        FOREACH (f IN [a2, b2, d1, d2, d3, c] | CREATE (c3)-[:CONTAINS]->(f))
        FOREACH (f IN [a1, b2, d1, d2, d3] | CREATE (c4)-[:CONTAINS]->(f))
        """,
        Map.of("token", TOKEN));
    accumulateAll();
  }

  private void accumulateAll() {
    // Repeated, so that later commits are accumulated from their parents as in production.
    for (int i = 0; i < 4; i++) {
      accumulator.updatePendingForRepository(session, TOKEN, REPO);
    }
  }

  private Map<String, FilteredCommitMetricsDto> totals(
      final List<String> inclusions, final List<String> exclusions) {
    return service.computeTotals(session, TOKEN, REPO, inclusions, exclusions);
  }

  private Map<String, Map<String, Double>> storedCommitMetrics(final String prefix) {
    final Map<String, Map<String, Double>> byHash = new HashMap<>();
    session
        .query(
            """
            MATCH (:Repository {name: 'repo'})-[:CONTAINS]->(c:Commit)
            RETURN c.hash AS hash, properties(c) AS properties
            """,
            Map.of())
        .queryResults()
        .forEach(
            row -> {
              final Map<String, Double> metrics = new HashMap<>();
              ((Map<?, ?>) row.get("properties"))
                  .forEach(
                      (key, value) -> {
                        if (((String) key).startsWith(prefix)) {
                          metrics.put(
                              ((String) key).substring(prefix.length()),
                              ((Number) value).doubleValue());
                        }
                      });
              byHash.put((String) row.get("hash"), metrics);
            });
    return byHash;
  }

  private static void assertMetrics(
      final Map<String, Double> expected, final Map<String, Double> actual) {
    assertEquals(expected.keySet(), actual.keySet());
    expected.forEach((name, value) -> assertEquals(value, actual.get(name), DELTA, name));
  }

  @Test
  void reproducesTheStoredTotalsWithoutFilter() {
    final Map<String, FilteredCommitMetricsDto> totals = totals(List.of(), List.of());
    final Map<String, Map<String, Double>> storedMetrics = storedCommitMetrics("metrics.");
    final Map<String, Map<String, Double>> storedCounts = storedCommitMetrics("metricFileCounts.");

    assertEquals(storedMetrics.keySet(), totals.keySet());
    for (final String hash : storedMetrics.keySet()) {
      assertMetrics(storedMetrics.get(hash), totals.get(hash).metrics());
      assertMetrics(storedCounts.get(hash), totals.get(hash).metricFileCounts());
    }
  }

  @Test
  void sumsOnlyTheFilesBelowTheIncludedDirectory() {
    final Map<String, FilteredCommitMetricsDto> totals = totals(List.of("pkg/**"), List.of());

    assertMetrics(Map.of("size", 26.0, "fileCount", 4.0), totals.get("c1").metrics());
    assertMetrics(Map.of("size", 36.0, "fileCount", 5.0), totals.get("c2").metrics());
    assertMetrics(Map.of("size", 36.0, "fileCount", 5.0), totals.get("c3").metrics());
    assertMetrics(Map.of("size", 31.0, "fileCount", 4.0), totals.get("c4").metrics());
    assertMetrics(Map.of("size", 5.0), totals.get("c3").metricFileCounts());
  }

  @Test
  void matchesThePathsBelowTheApplicationRoot() {
    final Map<String, FilteredCommitMetricsDto> totals = totals(List.of("A.java"), List.of());
    assertMetrics(Map.of("size", 12.0, "loc", 120.0, "fileCount", 1.0), totals.get("c3").metrics());

    // The application root is not part of the paths, and metrics no kept file has are left out.
    assertMetrics(
        Map.of("fileCount", 0.0), totals(List.of("app/**"), List.of()).get("c3").metrics());
  }

  @Test
  void matchesFilesOutsideOfApplicationsByTheirPathInTheRepository() {
    final Map<String, FilteredCommitMetricsDto> totals = totals(List.of("docs/*"), List.of());
    assertMetrics(Map.of("size", 7.0, "fileCount", 1.0), totals.get("c1").metrics());
    assertMetrics(Map.of("fileCount", 0.0), totals.get("c2").metrics());
  }

  @Test
  void excludesMatchingFiles() {
    final Map<String, FilteredCommitMetricsDto> totals =
        totals(List.of(), List.of("**/sub/**", "regex:D\\d"));
    assertMetrics(Map.of("size", 37.0, "loc", 120.0, "fileCount", 2.0), totals.get("c3").metrics());
  }

  @Test
  void leavesOutCommitsWhoseMetricsArePendingAndPicksThemUpOnceAccumulated() {
    session.query(
        """
        MATCH (r:Repository {name: 'repo'})-[:CONTAINS]->(c3:Commit {hash: 'c3'})
        MATCH (main:Branch {name: 'main'})
        CREATE (r)-[:CONTAINS]->(c5:Commit {hash: 'c5', commitDate: 5000})-[:BELONGS_TO]->(main)
        CREATE (c5)-[:HAS_FIRST_PARENT]->(c3)
        WITH c3, c5
        CALL (c3, c5) {
          MATCH (c3)-[:CONTAINS]->(f:FileRevision) WHERE f.hash <> 'c'
          CREATE (c5)-[:CONTAINS]->(f)
        }
        WITH c5
        MATCH (sub:Directory {name: 'sub'})
        CREATE (sub)-[:CONTAINS]->(e:FileRevision {name: 'E.java', filePath: 'app/pkg/sub/E.java',
          hash: 'e', repoName: 'repo', hasFileData: false})
        CREATE (c5)-[:CONTAINS]->(e)
        """,
        Map.of());
    accumulateAll();
    assertFalse(totals(List.of("pkg/**"), List.of()).containsKey("c5"));

    session.query(
        "MATCH (e:FileRevision {hash: 'e'}) SET e.hasFileData = true, e.`metrics.size` = 40.0",
        Map.of());
    accumulateAll();

    final Map<String, FilteredCommitMetricsDto> totals = totals(List.of("pkg/**"), List.of());
    assertTrue(totals.containsKey("c5"));
    assertMetrics(Map.of("size", 71.0, "fileCount", 5.0), totals.get("c5").metrics());
  }

  @Test
  void servesTheTotalsOverHttp() {
    given()
        .contentType(ContentType.JSON)
        .body(Map.of("inclusionExpressions", List.of("pkg/**"), "exclusionExpressions", List.of()))
        .when()
        .post("/v3/landscapes/{token}/commit-tree/{repo}/metrics", TOKEN, REPO)
        .then()
        .statusCode(200)
        .body("c2.metrics.size", org.hamcrest.Matchers.equalTo(36.0f))
        .body("c2.metricFileCounts.size", org.hamcrest.Matchers.equalTo(5.0f));

    given()
        .contentType(ContentType.JSON)
        .body(Map.of())
        .when()
        .post("/v3/landscapes/{token}/commit-tree/{repo}/metrics", TOKEN, "missing")
        .then()
        .statusCode(404);
  }
}
