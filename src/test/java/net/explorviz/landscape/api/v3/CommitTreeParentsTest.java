package net.explorviz.landscape.api.v3;

import static io.restassured.RestAssured.given;
import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

@QuarkusTest
class CommitTreeParentsTest {

  private static final String TOKEN = "commit-tree-parents-test";
  private static final String REPO = "repo";

  @Inject SessionFactory sessionFactory;

  /**
   * <pre>
   * main: c1 - c2 - c4 (merge of c3)
   * side:   \- c3 -/
   * </pre>
   */
  @BeforeEach
  void setUp() {
    final Session session = sessionFactory.openSession();
    resetDatabase(session);
    session.query(
        """
        CREATE (l:Landscape {tokenId: $token})
        CREATE (l)-[:CONTAINS]->(r:Repository {name: 'repo'})
        CREATE (main:Branch {name: 'main'}), (side:Branch {name: 'side'})
        CREATE (r)-[:CONTAINS]->(main), (r)-[:CONTAINS]->(side)
        CREATE (r)-[:CONTAINS]->(c1:Commit {hash: 'c1', commitDate: 1000, authorDate: 1000})
          -[:BELONGS_TO]->(main)
        CREATE (r)-[:CONTAINS]->(c2:Commit {hash: 'c2', commitDate: 2000, authorDate: 2000})
          -[:BELONGS_TO]->(main)
        CREATE (r)-[:CONTAINS]->(c3:Commit {hash: 'c3', commitDate: 3000, authorDate: 3000})
          -[:BELONGS_TO]->(side)
        CREATE (r)-[:CONTAINS]->(c4:Commit {hash: 'c4', commitDate: 4000, authorDate: 4000})
          -[:BELONGS_TO]->(main)
        CREATE (c2)-[:HAS_FIRST_PARENT]->(c1), (c3)-[:HAS_FIRST_PARENT]->(c1),
          (c4)-[:HAS_FIRST_PARENT]->(c2), (c4)-[:HAS_MISC_PARENT]->(c3)
        """,
        Map.of("token", TOKEN));
  }

  @Test
  void reportsParentsOfEveryCommitFirstParentFirst() {
    given()
        .queryParam("firstParentOnly", false)
        .when()
        .get("/v3/landscapes/{token}/commit-tree/{repo}", TOKEN, REPO)
        .then()
        .statusCode(200)
        .body("branches.find { it.name == 'main' }.commits.hash", contains("c1", "c2", "c4"))
        .body("branches.find { it.name == 'main' }.commits[0].parents", nullValue())
        .body("branches.find { it.name == 'main' }.commits[1].parents", contains("c1"))
        .body("branches.find { it.name == 'main' }.commits[2].parents", contains("c2", "c3"))
        .body("branches.find { it.name == 'side' }.commits[0].parents", contains("c1"))
        .body("branches.find { it.name == 'side' }.branchPoint.commit", is("c1"));
  }
}
