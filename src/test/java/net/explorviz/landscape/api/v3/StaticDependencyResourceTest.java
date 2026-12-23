package net.explorviz.landscape.api.v3;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.StaticDependencyDto;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;
import net.explorviz.landscape.repository.StaticDependencyWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

@QuarkusTest
class StaticDependencyResourceTest {

  private static final String TOKEN = "mytokenvalue";
  private static final String REPO = "static-dependencies-example";

  @Inject SessionFactory sessionFactory;
  @Inject StaticDependencyWriter staticDependencyWriter;

  @BeforeEach
  void setup() {
    given().get("/example/purge").then().statusCode(200);
    given().get("/example/staticDependencies").then().statusCode(200);
  }

  @Test
  void importsAreResolvedToFilesOfTheCommit() {
    assertEquals(
        Set.of(
            "UserService.java->UserRepository.java",
            "UserService.java->User.java",
            "UserService.java->DateUtil.java",
            "OrderService.java->OrderRepository.java",
            "OrderService.java->Order.java",
            "OrderService.java->DateUtil.java",
            "PaymentService.java->PaymentRepository.java",
            "PaymentService.java->Payment.java",
            "PaymentService.java->ValidationUtil.java",
            "UserServiceImpl.java->UserRepository.java",
            "UserServiceImpl.java->User.java",
            "OrderServiceImpl.java->OrderRepository.java",
            "OrderServiceImpl.java->Order.java"),
        fetch("imports", "commit2", StaticDependencyType.IMPORT));
  }

  @Test
  void importsOfFilesNotInTheCommitAreIgnored() {
    // Commit 1 contains only the model classes, which import nothing.
    assertEquals(Set.of(), fetch("imports", "commit1", StaticDependencyType.IMPORT));
  }

  @Test
  void extendsAndImplements() {
    assertEquals(
        Set.of(
            "UserServiceImpl.java->UserService.java",
            "OrderServiceImpl.java->OrderService.java",
            "User.java->BaseEntity.java",
            "Order.java->BaseEntity.java",
            "Payment.java->BaseEntity.java",
            // The inner class Admin extends User, a dependency of the file on itself.
            "User.java->User.java"),
        fetch("extends", "commit2", StaticDependencyType.EXTENDS));
    assertEquals(
        Set.of(
            "UserServiceImpl.java->UserService.java",
            "OrderServiceImpl.java->OrderService.java",
            // Order implements the inner interface Payment.Listener.
            "Order.java->Payment.java"),
        fetch("implements", "commit2", StaticDependencyType.IMPLEMENTS));
  }

  @Test
  void methodCalls() {
    assertEquals(
        Set.of(
            "UserService.java->UserServiceImpl.java",
            "OrderService.java->OrderServiceImpl.java",
            "OrderService.java->PaymentService.java",
            "PaymentService.java->UserServiceImpl.java",
            "PaymentService.java->Payment.java",
            // A recursive call is a dependency of the file on itself.
            "PaymentService.java->PaymentService.java"),
        fetch("methodCalls", "commit2", StaticDependencyType.CALLS));
  }

  @Test
  void methodCallsAreStoredAsRelationshipsBetweenFunctions() {
    final Set<String> calls = new java.util.HashSet<>();
    sessionFactory
        .openSession()
        .query(
            """
            MATCH (sc:Clazz)-[:CONTAINS]->(s:Function)-[:CALLS]->(t:Function)
            MATCH (t)<-[:CONTAINS]-(tc:Clazz)
            RETURN sc.name + "." + s.name AS source,
              tc.name + "." + t.name + "/" + size([(t)-[:CONTAINS]->(p:Parameter) | p]) AS target
            """,
            Map.of())
        .queryResults()
        .forEach(row -> calls.add(row.get("source") + "->" + row.get("target")));

    // Of the overloads of UserServiceImpl.findUser, only the one with one parameter is called.
    // Without a number of arguments, all functions of the name are, here the only one. A method
    // that the class lacks is added to it.
    assertEquals(
        Set.of(
            "UserService.findUser->UserServiceImpl.findUser/1",
            "OrderService.createOrder->OrderServiceImpl.createOrder/0",
            "OrderService.createOrder->PaymentService.processPayment/0",
            "PaymentService.processPayment->UserServiceImpl.findUser/1",
            "PaymentService.processPayment->Payment.Payment/0",
            "PaymentService.processPayment->PaymentService.processPayment/0",
            "UserController.handleRequest->UserService.findUser/0",
            "OrderController.handleOrder->OrderService.createOrder/0",
            "OrderController.handleOrder->OrderService.missing/0"),
        calls);
  }

  @Test
  void methodsThatAClassLacksAreAddedToItAsUnknownFunctions() {
    final Session session = sessionFactory.openSession();
    final String unknownFunctions =
        """
        MATCH (:Clazz {name: 'OrderService'})-[:CONTAINS]->(f:Function {unknown: true})
        RETURN collect(f.name)
        """;
    assertEquals(
        List.of("missing"), session.queryForObject(List.class, unknownFunctions, Map.of()));

    // Resolving the commit again does not add the function a second time.
    session
        .query("MATCH (c:Commit {hash: 'commit3'}) RETURN id(c) AS id", Map.of())
        .queryResults()
        .forEach(
            row ->
                staticDependencyWriter.writeForCommit(
                    session, ((Number) row.get("id")).longValue()));
    assertEquals(
        List.of("missing"), session.queryForObject(List.class, unknownFunctions, Map.of()));
  }

  @Test
  void fieldTypeUsagesResolveGenericTypes() {
    // Commit 3 lacks the implementations and repositories, but contains the controllers.
    assertEquals(
        Set.of(
            "UserService.java->User.java",
            "OrderService.java->Order.java",
            "PaymentService.java->Payment.java",
            "UserController.java->User.java",
            "OrderController.java->Order.java"),
        fetch("fieldTypeUsages", "commit3", StaticDependencyType.USES_TYPE));
  }

  @Test
  void dependenciesAreStoredAsRelationshipsBetweenClasses() {
    assertEquals(
        Set.of(
            "UserServiceImpl->UserService",
            "OrderServiceImpl->OrderService",
            "User->BaseEntity",
            "Order->BaseEntity",
            "Payment->BaseEntity",
            "Admin->User"),
        relationships("EXTENDS"));
    assertEquals(
        Set.of("UserServiceImpl->UserService", "OrderServiceImpl->OrderService", "Order->Listener"),
        relationships("IMPLEMENTS"));
    assertEquals(
        Set.of(
            "UserService->User",
            "OrderService->Order",
            "PaymentService->Payment",
            "UserController->User",
            "OrderController->Order"),
        relationships("USES_TYPE"));
  }

  @Test
  void relationshipsAreOnlyWrittenIfTheAnalysisRunAnalyzedDependencies() {
    final Session session = sessionFactory.openSession();
    session.query("MATCH (:Clazz)-[r:EXTENDS]->(:Clazz) DELETE r", Map.of());
    session.query("MATCH (c:Commit) REMOVE c.hasStaticDependencies", Map.of());
    final List<Long> commitIds =
        session
            .queryForObject(
                List.class,
                "MATCH (:Repository {name: $repo})-[:CONTAINS]->(c:Commit) RETURN collect(id(c))",
                Map.of("repo", REPO))
            .stream()
            .map(id -> ((Number) id).longValue())
            .toList();

    staticDependencyWriter.writeForCommits(session, TOKEN, REPO, commitIds);
    assertEquals(Set.of(), relationships("EXTENDS"));

    session.query(
        """
        MATCH (repo:Repository {name: $repo})
        CREATE (repo)-[:HAS_ANALYSIS_RUN]->(:AnalysisRun {startTime: 1,
          analyzeJavaDependencies: true})
        """,
        Map.of("repo", REPO));
    staticDependencyWriter.writeForCommits(session, TOKEN, REPO, commitIds);
    assertEquals(6, relationships("EXTENDS").size());
  }

  @Test
  void commitsWithResolvedFirstParentOnlyResolveTheirChangedFiles() {
    final Session session = sessionFactory.openSession();
    session.query("MATCH (:Clazz)-[r:EXTENDS]->(:Clazz) DELETE r", Map.of());
    session.query("MATCH (c:Commit) REMOVE c.hasStaticDependencies", Map.of());
    // commit2 adds Payment.java, whose class extends BaseEntity, and UserService.java, which
    // UserServiceImpl extends. OrderServiceImpl.java did not change, so it is not resolved again.
    final Map<String, Object> commits =
        session
            .query(
                """
                MATCH (:Repository {name: $repo})-[:CONTAINS]->(c1:Commit {hash: "commit1"})
                MATCH (:Repository {name: $repo})-[:CONTAINS]->(c2:Commit {hash: "commit2"})
                MERGE (c2)-[:HAS_FIRST_PARENT]->(c1)
                WITH c1, c2
                MATCH (c2)-[:CONTAINS]->(f:FileRevision)
                WHERE f.name IN ["Payment.java", "UserService.java"]
                MERGE (c2)-[:ADDED]->(f)
                RETURN DISTINCT id(c1) AS commit1, id(c2) AS commit2
                """,
                Map.of("repo", REPO))
            .queryResults()
            .iterator()
            .next();

    staticDependencyWriter.writeForCommit(session, ((Number) commits.get("commit1")).longValue());
    assertEquals(
        Set.of("User->BaseEntity", "Order->BaseEntity", "Admin->User"), relationships("EXTENDS"));

    staticDependencyWriter.writeForCommit(session, ((Number) commits.get("commit2")).longValue());
    assertEquals(
        Set.of(
            "User->BaseEntity",
            "Order->BaseEntity",
            "Payment->BaseEntity",
            "Admin->User",
            "UserServiceImpl->UserService"),
        relationships("EXTENDS"));
  }

  private Set<String> relationships(final String type) {
    final Set<String> relationships = new java.util.HashSet<>();
    sessionFactory
        .openSession()
        .query(
            "MATCH (s:Clazz)-[:" + type + "]->(t:Clazz) RETURN s.name AS source, t.name AS target",
            Map.of())
        .queryResults()
        .forEach(row -> relationships.add(row.get("source") + "->" + row.get("target")));
    return relationships;
  }

  @Test
  void unknownRepositoryYieldsNoDependencies() {
    final StaticDependencyDto[] dependencies =
        given()
            .queryParam("commitHash", "commit2")
            .queryParam("repositoryName", "unknown")
            .get("/v3/landscapes/" + TOKEN + "/staticDependencies/imports")
            .then()
            .statusCode(200)
            .extract()
            .as(StaticDependencyDto[].class);
    assertEquals(0, dependencies.length);
  }

  @Test
  void missingCommitHashIsRejected() {
    given().get("/v3/landscapes/" + TOKEN + "/staticDependencies/imports").then().statusCode(400);
  }

  @Test
  void dependenciesOfSeveralTypesAreFetchedTogether() {
    final List<StaticDependencyDto> dependencies =
        Arrays.asList(
            given()
                .queryParam("commitHash", "commit2")
                .queryParam("repositoryName", REPO)
                .queryParam("type", "EXTENDS", "IMPLEMENTS", "EXTENDS")
                .get("/v3/landscapes/" + TOKEN + "/staticDependencies")
                .then()
                .statusCode(200)
                .extract()
                .as(StaticDependencyDto[].class));

    final int extendsCount = fetch("extends", "commit2", StaticDependencyType.EXTENDS).size();
    final int implementsCount =
        fetch("implements", "commit2", StaticDependencyType.IMPLEMENTS).size();
    assertEquals(extendsCount + implementsCount, dependencies.size());
    assertEquals(
        Set.of(StaticDependencyType.EXTENDS, StaticDependencyType.IMPLEMENTS),
        dependencies.stream().map(StaticDependencyDto::type).collect(Collectors.toSet()));
    assertEquals(
        dependencies.size(),
        dependencies.stream().map(StaticDependencyDto::id).distinct().count(),
        "dependency ids must be unique");
  }

  @Test
  void fetchingDependenciesTogetherRequiresATypeAndKnownTypes() {
    given()
        .queryParam("commitHash", "commit2")
        .get("/v3/landscapes/" + TOKEN + "/staticDependencies")
        .then()
        .statusCode(400);
    given()
        .queryParam("commitHash", "commit2")
        .queryParam("type", "NO_SUCH_TYPE")
        .get("/v3/landscapes/" + TOKEN + "/staticDependencies")
        .then()
        .statusCode(404);
  }

  @Test
  void dependenciesOfComparedCommitsAreMarkedAsAddedRemovedOrUnchanged() {
    final List<StaticDependencyDto> dependencies =
        Arrays.asList(
            given()
                .queryParam("firstCommitHash", "commit2")
                .queryParam("secondCommitHash", "commit3")
                .queryParam("repositoryName", REPO)
                .queryParam("type", "IMPORT")
                .get("/v3/landscapes/" + TOKEN + "/staticDependencies/comparison")
                .then()
                .statusCode(200)
                .extract()
                .as(StaticDependencyDto[].class));

    assertEquals(
        dependencies.size(),
        dependencies.stream().map(StaticDependencyDto::id).distinct().count(),
        "dependency ids must be unique");
    final Map<String, String> fileNames = fileNamesById();
    final Map<String, CommitComparison> comparisons =
        dependencies.stream()
            .collect(
                Collectors.toMap(
                    d ->
                        fileNames.get(d.sourceBuildingId())
                            + "->"
                            + fileNames.get(d.targetBuildingId()),
                    StaticDependencyDto::commitComparison));

    assertEquals(
        Map.ofEntries(
            // Commit 3 keeps the services and models, but not the repositories and utilities.
            Map.entry("UserService.java->User.java", CommitComparison.UNCHANGED),
            Map.entry("OrderService.java->Order.java", CommitComparison.UNCHANGED),
            Map.entry("PaymentService.java->Payment.java", CommitComparison.UNCHANGED),
            // It adds the controllers.
            Map.entry("UserController.java->UserService.java", CommitComparison.ADDED),
            Map.entry("UserController.java->User.java", CommitComparison.ADDED),
            Map.entry("OrderController.java->OrderService.java", CommitComparison.ADDED),
            Map.entry("OrderController.java->Order.java", CommitComparison.ADDED),
            Map.entry("UserService.java->UserRepository.java", CommitComparison.REMOVED),
            Map.entry("UserService.java->DateUtil.java", CommitComparison.REMOVED),
            Map.entry("OrderService.java->OrderRepository.java", CommitComparison.REMOVED),
            Map.entry("OrderService.java->DateUtil.java", CommitComparison.REMOVED),
            Map.entry("PaymentService.java->PaymentRepository.java", CommitComparison.REMOVED),
            Map.entry("PaymentService.java->ValidationUtil.java", CommitComparison.REMOVED),
            Map.entry("UserServiceImpl.java->UserRepository.java", CommitComparison.REMOVED),
            Map.entry("UserServiceImpl.java->User.java", CommitComparison.REMOVED),
            Map.entry("OrderServiceImpl.java->OrderRepository.java", CommitComparison.REMOVED),
            Map.entry("OrderServiceImpl.java->Order.java", CommitComparison.REMOVED)),
        comparisons);
  }

  @Test
  void comparingDependenciesRequiresBothCommitsAndATypeAndKnownTypes() {
    given()
        .queryParam("firstCommitHash", "commit2")
        .queryParam("type", "IMPORT")
        .get("/v3/landscapes/" + TOKEN + "/staticDependencies/comparison")
        .then()
        .statusCode(400);
    given()
        .queryParam("firstCommitHash", "commit2")
        .queryParam("secondCommitHash", "commit3")
        .get("/v3/landscapes/" + TOKEN + "/staticDependencies/comparison")
        .then()
        .statusCode(400);
    given()
        .queryParam("firstCommitHash", "commit2")
        .queryParam("secondCommitHash", "commit3")
        .queryParam("type", "NO_SUCH_TYPE")
        .get("/v3/landscapes/" + TOKEN + "/staticDependencies/comparison")
        .then()
        .statusCode(404);
  }

  /** Fetches dependencies and returns them as "sourceFileName->targetFileName". */
  private Set<String> fetch(
      final String endpoint, final String commitHash, final StaticDependencyType expectedType) {
    final List<StaticDependencyDto> dependencies =
        Arrays.asList(
            given()
                .queryParam("commitHash", commitHash)
                .queryParam("repositoryName", REPO)
                .get("/v3/landscapes/" + TOKEN + "/staticDependencies/" + endpoint)
                .then()
                .statusCode(200)
                .extract()
                .as(StaticDependencyDto[].class));

    dependencies.forEach(d -> assertEquals(expectedType, d.type()));
    assertEquals(
        dependencies.size(),
        dependencies.stream().map(StaticDependencyDto::id).distinct().count(),
        "dependency ids must be unique");

    final Map<String, String> fileNames = fileNamesById();
    return dependencies.stream()
        .map(d -> fileNames.get(d.sourceBuildingId()) + "->" + fileNames.get(d.targetBuildingId()))
        .collect(Collectors.toSet());
  }

  private Map<String, String> fileNamesById() {
    final Map<String, String> fileNames = new HashMap<>();
    sessionFactory
        .openSession()
        .query("MATCH (f:FileRevision) RETURN toString(id(f)) AS id, f.name AS name", Map.of())
        .queryResults()
        .forEach(row -> fileNames.put((String) row.get("id"), (String) row.get("name")));
    return fileNames;
  }
}
