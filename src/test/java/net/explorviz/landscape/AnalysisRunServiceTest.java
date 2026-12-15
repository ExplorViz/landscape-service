package net.explorviz.landscape;

import static io.restassured.RestAssured.given;
import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.protobuf.Timestamp;
import io.quarkus.grpc.GrpcClient;
import io.quarkus.test.common.http.TestHTTPEndpoint;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import net.explorviz.landscape.api.v3.EvolutionResource;
import net.explorviz.landscape.messaging.service.LandscapeDeletionService;
import net.explorviz.landscape.ogm.AnalysisRun;
import net.explorviz.landscape.ogm.Repository;
import net.explorviz.landscape.proto.AnalysisConfiguration;
import net.explorviz.landscape.proto.AnalysisRunData;
import net.explorviz.landscape.proto.AnalysisRunService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

@QuarkusTest
@TestHTTPEndpoint(EvolutionResource.class)
class AnalysisRunServiceTest {

  private static final String TOKEN = "analysis-run-token";
  private static final String REPOSITORY = "analyzed-repo";
  private static final Instant FIRST_START = Instant.parse("2026-12-01T08:00:00Z");
  private static final Instant SECOND_START = Instant.parse("2026-12-15T09:30:00Z");

  @GrpcClient AnalysisRunService analysisRunService;

  @Inject SessionFactory sessionFactory;

  @Inject LandscapeDeletionService landscapeDeletionService;

  private Session session;

  @BeforeEach
  void init() {
    session = sessionFactory.openSession();
    resetDatabase(session);
  }

  @Test
  void returnsAllRunsOfARepositoryLatestFirst() {
    persist(
        FIRST_START,
        AnalysisConfiguration.newBuilder()
            .setRunMode("ci")
            .setRepositoryUrl("https://example.org/group/analyzed-repo.git")
            .setBranch("main")
            .setIncludeExpressions("src/**")
            .putApplicationPaths("frontend", "web")
            .putApplicationPaths("backend", "")
            .setIncludeDataStructures(true)
            .setCommitAnalysisLimit(100)
            .setCommitSamplingPeriod("WEEK")
            .setFirstParentCommitsOnly(true)
            .setAnonymized(true)
            .setSocialDataTimeFrameDays(30)
            .build());
    persist(
        SECOND_START,
        AnalysisConfiguration.newBuilder()
            .setRunMode("api")
            .setBranch("develop")
            .setAnalyzeAllBranches(true)
            .build());

    given()
        .pathParam("landscapeToken", TOKEN)
        .get("/analysis-runs/{repositoryName}", REPOSITORY)
        .then()
        .statusCode(200)
        .body("startTime", contains(SECOND_START.toString(), FIRST_START.toString()))
        .body("[0].configuration.runMode", equalTo("api"))
        .body("[0].configuration.branch", equalTo("develop"))
        .body("[0].configuration.analyzeAllBranches", equalTo(true))
        // Options that were not configured are left out.
        .body("[0].configuration", not(hasKey("commitAnalysisLimit")))
        .body("[0].configuration", not(hasKey("includeExpressions")))
        .body("[1].configuration.runMode", equalTo("ci"))
        .body(
            "[1].configuration.repositoryUrl",
            equalTo("https://example.org/group/analyzed-repo.git"))
        .body("[1].configuration.includeExpressions", equalTo("src/**"))
        .body(
            "[1].configuration.applicationPaths", equalTo(Map.of("frontend", "web", "backend", "")))
        .body("[1].configuration.includeDataStructures", equalTo(true))
        .body("[1].configuration.commitAnalysisLimit", equalTo(100))
        .body("[1].configuration.commitSamplingPeriod", equalTo("WEEK"))
        .body("[1].configuration.firstParentCommitsOnly", equalTo(true))
        .body("[1].configuration.anonymized", equalTo(true))
        .body("[1].configuration.socialDataTimeFrameDays", equalTo(30));
  }

  @Test
  void returnsNoRunsForAnUnknownRepository() {
    given()
        .pathParam("landscapeToken", TOKEN)
        .get("/analysis-runs/{repositoryName}", "unknown")
        .then()
        .statusCode(200)
        .body("$", empty());
  }

  @Test
  void deletesTheRunsWithTheirLandscape() {
    persist(FIRST_START, AnalysisConfiguration.newBuilder().setBranch("main").build());

    landscapeDeletionService.deleteLandscapeData(TOKEN);

    assertEquals(0, session.countEntitiesOfType(AnalysisRun.class));
    assertEquals(0, session.countEntitiesOfType(Repository.class));
  }

  private void persist(final Instant startTime, final AnalysisConfiguration configuration) {
    analysisRunService
        .persistAnalysisRun(
            AnalysisRunData.newBuilder()
                .setLandscapeToken(TOKEN)
                .setRepositoryName(REPOSITORY)
                .setStartTime(
                    Timestamp.newBuilder()
                        .setSeconds(startTime.getEpochSecond())
                        .setNanos(startTime.getNano()))
                .setConfiguration(configuration)
                .build())
        .await()
        .atMost(Duration.ofSeconds(30));
  }
}
