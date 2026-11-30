package net.explorviz.landscape.api.v3;

import static io.restassured.RestAssured.given;
import static net.explorviz.landscape.util.FlatLandscapeComparator.assertLandscapeIdsValid;
import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.quarkus.test.common.http.TestHTTPEndpoint;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.explorviz.landscape.api.v3.model.MetricValue;
import net.explorviz.landscape.api.v3.model.TypeOfAnalysis;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.api.v3.model.landscape.CityDto;
import net.explorviz.landscape.api.v3.model.landscape.DistrictDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatBaseModel;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.api.v3.model.landscape.ModelType;
import net.explorviz.landscape.messaging.service.LandscapeDeletionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

@QuarkusTest
@TestHTTPEndpoint(GenericStructureResource.class)
class GenericStructureResourceTest {

  private static final String TOKEN = "generic-token";
  private static final String OTHER_TOKEN = "other-token";
  private static final String DATASET = "sales";

  private static final String DATASET_BODY =
      """
      {
        "cities": [
          {
            "name": "europe",
            "districts": [
              {
                "name": "germany",
                "districts": [
                  { "name": "north", "buildings": [ { "name": "kiel", "metrics": { "revenue": 3 } } ] }
                ],
                "buildings": [ { "name": "berlin", "metrics": { "revenue": 12.5, "staff": 40 } } ]
              }
            ],
            "buildings": [ { "name": "headquarters" } ]
          },
          { "name": "asia" }
        ]
      }
      """;

  @TestHTTPEndpoint(StructureResource.class)
  @TestHTTPResource("/runtime")
  String runtimeStructureUrl;

  @Inject SessionFactory sessionFactory;

  @Inject LandscapeDeletionService landscapeDeletionService;

  private Session session;

  @BeforeEach
  void setUp() {
    session = sessionFactory.openSession();
    resetDatabase(session);
  }

  @Test
  void uploadedDatasetIsReturnedAsFlatLandscape() {
    putDataset(TOKEN, DATASET, DATASET_BODY);

    final FlatLandscapeDto landscape = getDataset(TOKEN, DATASET);

    assertEquals(TOKEN, landscape.landscapeToken());
    assertLandscapeIdsValid(landscape);
    assertEquals(
        Set.of("europe", "asia"), namesOf(landscape.cities().values(), CityDto::flatBaseModel));
    assertEquals(
        Set.of("germany", "north"),
        namesOf(landscape.districts().values(), DistrictDto::flatBaseModel));
    assertEquals(
        Set.of("kiel", "berlin", "headquarters"),
        namesOf(landscape.buildings().values(), BuildingDto::flatBaseModel));

    final CityDto europe = cityByName(landscape, "europe");
    final DistrictDto germany = districtByFqn(landscape, "germany");
    final DistrictDto north = districtByFqn(landscape, "germany/north");
    final BuildingDto headquarters = buildingByFqn(landscape, "headquarters");
    final BuildingDto berlin = buildingByFqn(landscape, "germany/berlin");
    final BuildingDto kiel = buildingByFqn(landscape, "germany/north/kiel");

    final String europeId = europe.flatBaseModel().id();
    final String germanyId = germany.flatBaseModel().id();
    final String northId = north.flatBaseModel().id();

    assertEquals(ModelType.GENERIC, europe.flatBaseModel().type());
    assertEquals(TypeOfAnalysis.GENERIC, europe.flatBaseModel().originOfData());
    assertEquals(List.of(germanyId), europe.districtIds());
    assertEquals(List.of(headquarters.flatBaseModel().id()), europe.buildingIds());
    assertEquals(Set.of(germanyId, northId), Set.copyOf(europe.allContainedDistrictIds()));
    assertEquals(3, europe.allContainedBuildingIds().size());

    assertEquals(europeId, germany.parentCityId());
    assertNull(germany.parentDistrictId());
    assertEquals(List.of(northId), germany.districtIds());
    assertEquals(List.of(berlin.flatBaseModel().id()), germany.buildingIds());
    assertEquals(germanyId, north.parentDistrictId());

    assertEquals(europeId, headquarters.parentCityId());
    assertNull(headquarters.parentDistrictId());
    assertEquals(germanyId, berlin.parentDistrictId());
    assertEquals(northId, kiel.parentDistrictId());
    assertEquals(europeId, kiel.parentCityId());

    assertEquals(
        Map.of("revenue", new MetricValue("12.5"), "staff", new MetricValue("40.0")),
        berlin.metrics());
  }

  @Test
  void uploadReplacesDatasetOfSameName() {
    putDataset(TOKEN, DATASET, DATASET_BODY);
    putDataset(
        TOKEN,
        DATASET,
        "{\"cities\": [{\"name\": \"africa\", \"buildings\": [{\"name\": \"x\"}]}]}");

    final FlatLandscapeDto landscape = getDataset(TOKEN, DATASET);

    assertEquals(Set.of("africa"), namesOf(landscape.cities().values(), CityDto::flatBaseModel));
    assertEquals(1, landscape.buildings().size());
    assertEquals(4, countNodes());
  }

  @Test
  void datasetsAreSeparatedByNameAndLandscape() {
    putDataset(TOKEN, DATASET, DATASET_BODY);
    putDataset(TOKEN, "costs", "{\"cities\": [{\"name\": \"only\"}]}");
    putDataset(OTHER_TOKEN, DATASET, "{\"cities\": []}");

    given()
        .pathParam("landscapeToken", TOKEN)
        .get()
        .then()
        .statusCode(200)
        .body("$", contains("costs", DATASET));

    assertEquals(
        Set.of("only"),
        namesOf(getDataset(TOKEN, "costs").cities().values(), CityDto::flatBaseModel));
    assertEquals(2, getDataset(TOKEN, DATASET).cities().size());
    assertEquals(0, getDataset(OTHER_TOKEN, DATASET).cities().size());
  }

  @Test
  void unknownDatasetIsNotFound() {
    given().pathParam("landscapeToken", TOKEN).get("/{name}", DATASET).then().statusCode(404);
    given().pathParam("landscapeToken", TOKEN).delete("/{name}", DATASET).then().statusCode(404);
    given().pathParam("landscapeToken", TOKEN).get().then().statusCode(200).body("$", empty());
  }

  @Test
  void deleteRemovesDatasetButKeepsOthers() {
    putDataset(TOKEN, DATASET, DATASET_BODY);
    putDataset(TOKEN, "costs", "{\"cities\": [{\"name\": \"only\"}]}");

    given().pathParam("landscapeToken", TOKEN).delete("/{name}", DATASET).then().statusCode(204);

    given().pathParam("landscapeToken", TOKEN).get("/{name}", DATASET).then().statusCode(404);
    assertEquals(1, getDataset(TOKEN, "costs").cities().size());
    // Landscape, dataset "costs" and its single city
    assertEquals(3, countNodes());
  }

  @Test
  void invalidDatasetIsRejectedWithoutChangingStoredData() {
    putDataset(TOKEN, DATASET, DATASET_BODY);

    given()
        .pathParam("landscapeToken", TOKEN)
        .contentType(ContentType.JSON)
        .body("{\"cities\": [{\"name\": \"a\"}, {\"name\": \"a\"}]}")
        .put("/{name}", DATASET)
        .then()
        .statusCode(400);

    assertEquals(2, getDataset(TOKEN, DATASET).cities().size());
  }

  @Test
  void genericDataDoesNotLeakIntoRuntimeStructure() {
    putDataset(TOKEN, DATASET, DATASET_BODY);

    final FlatLandscapeDto runtime =
        given()
            .pathParam("landscapeToken", TOKEN)
            .get(runtimeStructureUrl)
            .then()
            .statusCode(200)
            .extract()
            .as(FlatLandscapeDto.class);

    assertEquals(0, runtime.cities().size());
  }

  @Test
  void landscapeDeletionRemovesGenericData() {
    putDataset(TOKEN, DATASET, DATASET_BODY);

    landscapeDeletionService.deleteLandscapeData(TOKEN);

    assertEquals(0, countNodes());
  }

  private static void putDataset(final String token, final String name, final String body) {
    given()
        .pathParam("landscapeToken", token)
        .contentType(ContentType.JSON)
        .body(body)
        .put("/{name}", name)
        .then()
        .statusCode(204);
  }

  private static FlatLandscapeDto getDataset(final String token, final String name) {
    return given()
        .pathParam("landscapeToken", token)
        .get("/{name}", name)
        .then()
        .statusCode(200)
        .extract()
        .as(FlatLandscapeDto.class);
  }

  private long countNodes() {
    return session.queryForObject(Long.class, "MATCH (n) RETURN count(n)", Map.of());
  }

  private static <T> Set<String> namesOf(
      final Collection<T> models, final Function<T, FlatBaseModel> toBaseModel) {
    return models.stream()
        .map(model -> toBaseModel.apply(model).name())
        .collect(Collectors.toSet());
  }

  private static CityDto cityByName(final FlatLandscapeDto landscape, final String name) {
    return landscape.cities().values().stream()
        .filter(city -> name.equals(city.flatBaseModel().name()))
        .findFirst()
        .orElseThrow();
  }

  private static DistrictDto districtByFqn(final FlatLandscapeDto landscape, final String fqn) {
    return landscape.districts().values().stream()
        .filter(district -> fqn.equals(district.flatBaseModel().fqn()))
        .findFirst()
        .orElseThrow();
  }

  private static BuildingDto buildingByFqn(final FlatLandscapeDto landscape, final String fqn) {
    return landscape.buildings().values().stream()
        .filter(building -> fqn.equals(building.flatBaseModel().fqn()))
        .findFirst()
        .orElseThrow();
  }
}
