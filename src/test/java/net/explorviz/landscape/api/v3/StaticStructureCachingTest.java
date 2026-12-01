package net.explorviz.landscape.api.v3;

import static io.restassured.RestAssured.given;
import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.protobuf.Timestamp;
import io.quarkus.grpc.GrpcClient;
import io.quarkus.test.common.http.TestHTTPEndpoint;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.explorviz.landscape.messaging.service.LandscapeDeletionService;
import net.explorviz.landscape.proto.CommitData;
import net.explorviz.landscape.proto.CommitService;
import net.explorviz.landscape.proto.FileData;
import net.explorviz.landscape.proto.FileDataService;
import net.explorviz.landscape.proto.FileIdentifier;
import net.explorviz.landscape.proto.Language;
import net.explorviz.landscape.proto.StateDataRequest;
import net.explorviz.landscape.proto.StateDataService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

/**
 * The responses with the static structure of commits are kept (see {@code StaticStructureCache}).
 * Whatever changes the data they are built from must be seen by the next request.
 */
@QuarkusTest
@TestHTTPEndpoint(StructureResource.class)
class StaticStructureCachingTest {

  private static final String TOKEN = "caching-token";
  private static final String REPO = "myrepo";
  private static final String BRANCH = "main";
  private static final Duration GRPC_TIMEOUT = Duration.ofSeconds(10);

  @GrpcClient CommitService commitService;
  @GrpcClient StateDataService stateDataService;
  @GrpcClient FileDataService fileDataService;

  @Inject SessionFactory sessionFactory;
  @Inject LandscapeDeletionService landscapeDeletionService;

  private Session session;

  @BeforeEach
  void analyzeFirstCommit() {
    session = sessionFactory.openSession();
    resetDatabase(session);

    stateDataService
        .getStateData(
            StateDataRequest.newBuilder()
                .setLandscapeToken(TOKEN)
                .setRepositoryName(REPO)
                .setBranchName(BRANCH)
                .putApplicationPaths("myapp", "")
                .build())
        .await()
        .atMost(GRPC_TIMEOUT);

    persistCommit("commit1", null, 1, "src/File1.java", "hash1");
  }

  private void persistCommit(
      final String commitHash,
      final String parentHash,
      final long authorSeconds,
      final String addedFilePath,
      final String addedFileHash) {
    final CommitData.Builder commit =
        CommitData.newBuilder()
            .setCommitId(commitHash)
            .setRepositoryName(REPO)
            .setBranchName(BRANCH)
            .setLandscapeToken(TOKEN)
            .setAuthorDate(Timestamp.newBuilder().setSeconds(authorSeconds).build())
            .addAddedFiles(
                FileIdentifier.newBuilder()
                    .setFilePath(addedFilePath)
                    .setFileHash(addedFileHash)
                    .build());
    if (parentHash != null) {
      commit.setParentCommitId(parentHash);
    }
    commitService.persistCommit(commit.build()).await().atMost(GRPC_TIMEOUT);
  }

  private void persistFile(final String filePath, final String fileHash, final double lines) {
    fileDataService
        .persistFile(
            FileData.newBuilder()
                .setLandscapeToken(TOKEN)
                .setRepositoryName(REPO)
                .setFilePath(filePath)
                .setFileHash(fileHash)
                .setLanguage(Language.JAVA)
                .putMetrics("lines", lines)
                .build())
        .await()
        .atMost(GRPC_TIMEOUT);
  }

  private static Response requestStructure(final String commitHash) {
    return given()
        .contentType(ContentType.JSON)
        .body(
            Map.of(
                "repositories",
                List.of(Map.of("repositoryName", REPO, "commitHashes", List.of(commitHash)))))
        .when()
        .post("/evolution/batch", TOKEN)
        .then()
        .statusCode(200)
        .extract()
        .response();
  }

  private static JsonPath structure(final String commitHash) {
    return requestStructure(commitHash).jsonPath();
  }

  private static Set<String> names(final JsonPath structure, final String kind) {
    final Map<String, Map<String, Object>> models = structure.getMap(kind);
    return models.values().stream()
        .map(model -> (String) model.get("name"))
        .collect(Collectors.toSet());
  }

  private static Map<String, Object> building(final JsonPath structure, final String name) {
    final Map<String, Map<String, Object>> buildings = structure.getMap("buildings");
    return buildings.values().stream()
        .filter(building -> name.equals(building.get("name")))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void aKeptResponseIsSentUntilTheLandscapeChanges() {
    assertEquals(Set.of("File1.java"), names(structure("commit1"), "buildings"));

    // Written past everything that tells the cache of changes, so that a response that was read
    // from the database again is told apart from the kept one.
    session.query(
        "MATCH (f:FileRevision {name: 'File1.java'}) SET f.name = 'Renamed.java'", Map.of());

    assertEquals(Set.of("File1.java"), names(structure("commit1"), "buildings"));

    persistCommit("commit2", "commit1", 2, "src/File2.java", "hash2");

    assertEquals(Set.of("Renamed.java"), names(structure("commit1"), "buildings"));
  }

  @Test
  void theSameStructureIsSentCompressedAndUncompressed() {
    final Response compressed = requestStructure("commit1");
    assertEquals("gzip", compressed.header("Content-Encoding"));

    final Response uncompressed =
        given()
            .config(
                io.restassured.RestAssured.config()
                    .decoderConfig(
                        io.restassured.config.DecoderConfig.decoderConfig().noContentDecoders()))
            .contentType(ContentType.JSON)
            .body(
                Map.of(
                    "repositories",
                    List.of(Map.of("repositoryName", REPO, "commitHashes", List.of("commit1")))))
            .when()
            .post("/evolution/batch", TOKEN)
            .then()
            .statusCode(200)
            .extract()
            .response();

    assertNull(uncompressed.header("Content-Encoding"));
    assertEquals(compressed.asString(), uncompressed.asString());
    assertTrue(compressed.contentType().startsWith("application/json"));
  }

  @Test
  void theHashOfAFileIsNotSent() {
    persistFile("src/File1.java", "hash1", 42d);

    final Map<String, Object> building = building(structure("commit1"), "File1.java");

    assertNotNull(building.get("metrics"));
    assertNull(building.get("fileHash"));
  }

  @Test
  void fileDataOfACommitIsSeenByTheNextRequest() {
    assertNull(building(structure("commit1"), "File1.java").get("metrics"));

    persistFile("src/File1.java", "hash1", 42d);

    assertNotNull(building(structure("commit1"), "File1.java").get("metrics"));
  }

  @Test
  void aCommitIsSeenByTheNextRequest() {
    assertTrue(names(structure("commit2"), "buildings").isEmpty());

    persistCommit("commit2", "commit1", 2, "src/File2.java", "hash2");

    assertEquals(Set.of("File1.java", "File2.java"), names(structure("commit2"), "buildings"));
  }

  @Test
  void aRenamedCityIsSeenByTheNextRequest() {
    final Map<String, Map<String, Object>> cities = structure("commit1").getMap("cities");
    final String cityId = cities.keySet().iterator().next();

    given()
        .contentType(ContentType.JSON)
        .body(Map.of("name", "A better name"))
        .when()
        .patch("/cities/{cityId}", TOKEN, cityId)
        .then()
        .statusCode(200);

    assertEquals(Set.of("A better name"), names(structure("commit1"), "cities"));
  }

  @Test
  void aDeletedLandscapeIsSeenByTheNextRequest() {
    assertEquals(Set.of("File1.java"), names(structure("commit1"), "buildings"));

    landscapeDeletionService.deleteLandscapeData(TOKEN);

    assertTrue(names(structure("commit1"), "buildings").isEmpty());
  }
}
