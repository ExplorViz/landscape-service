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
import net.explorviz.landscape.api.v3.model.StaticDependencyDto;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.SessionFactory;

@QuarkusTest
class StaticDependencyResourceTest {

  private static final String TOKEN = "mytokenvalue";
  private static final String REPO = "static-dependencies-example";

  @Inject SessionFactory sessionFactory;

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
            "Payment.java->BaseEntity.java"),
        fetch("extends", "commit2", StaticDependencyType.EXTENDS));
    assertEquals(
        Set.of(
            "UserServiceImpl.java->UserService.java", "OrderServiceImpl.java->OrderService.java"),
        fetch("implements", "commit2", StaticDependencyType.IMPLEMENTS));
  }

  @Test
  void methodCalls() {
    assertEquals(
        Set.of(
            "UserService.java->UserServiceImpl.java",
            "OrderService.java->OrderServiceImpl.java",
            "OrderService.java->PaymentService.java",
            "PaymentService.java->UserServiceImpl.java"),
        fetch("methodCalls", "commit2", StaticDependencyType.CALLS));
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

    final Map<String, String> fileNames = new HashMap<>();
    sessionFactory
        .openSession()
        .query("MATCH (f:FileRevision) RETURN toString(id(f)) AS id, f.name AS name", Map.of())
        .queryResults()
        .forEach(row -> fileNames.put((String) row.get("id"), (String) row.get("name")));

    return dependencies.stream()
        .map(d -> fileNames.get(d.sourceBuildingId()) + "->" + fileNames.get(d.targetBuildingId()))
        .collect(Collectors.toSet());
  }
}
