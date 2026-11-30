package net.explorviz.landscape.api.v3;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.BadRequestException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.explorviz.landscape.api.v3.model.generic.GenericBuildingRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericCityRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericDatasetRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericDistrictRequest;
import org.junit.jupiter.api.Test;

class GenericDatasetValidatorTest {

  @Test
  void acceptsNestedDataset() {
    final GenericDatasetRequest request =
        dataset(
            city(
                "city",
                List.of(
                    district(
                        "district",
                        List.of(district("sub", List.of(), List.of(building("building")))),
                        List.of(building("building")))),
                List.of(new GenericBuildingRequest("building", Map.of("loc", 12.5)))));

    assertDoesNotThrow(() -> GenericDatasetValidator.validate(request));
  }

  @Test
  void acceptsEmptyDatasetAndOmittedChildren() {
    assertDoesNotThrow(() -> GenericDatasetValidator.validate(dataset()));
    assertDoesNotThrow(
        () ->
            GenericDatasetValidator.validate(dataset(new GenericCityRequest("city", null, null))));
  }

  @Test
  void rejectsMissingBodyOrCities() {
    assertInvalid(null, "cities list");
    assertInvalid(new GenericDatasetRequest(null), "cities list");
  }

  @Test
  void rejectsNullElements() {
    assertInvalid(new GenericDatasetRequest(Arrays.asList((GenericCityRequest) null)), "Cities");
    assertInvalid(
        dataset(city("city", Arrays.asList((GenericDistrictRequest) null), List.of())),
        "Districts must not be null (in: city)");
    assertInvalid(
        dataset(city("city", List.of(), Arrays.asList((GenericBuildingRequest) null))),
        "Buildings must not be null (in: city)");
  }

  @Test
  void rejectsBlankNames() {
    assertInvalid(dataset(city(" ", List.of(), List.of())), "non-blank (in: dataset)");
    assertInvalid(
        dataset(city("city", List.of(district(null, List.of(), List.of())), List.of())),
        "non-blank (in: city)");
    assertInvalid(
        dataset(
            city(
                "city",
                List.of(district("district", List.of(), List.of(building("")))),
                List.of())),
        "non-blank (in: city/district)");
  }

  @Test
  void rejectsDuplicateSiblingNames() {
    assertInvalid(
        dataset(city("city", List.of(), List.of()), city("city", List.of(), List.of())),
        "Duplicate name \"city\" (in: dataset)");
    // A district and a building of the same name would share a fully qualified name.
    assertInvalid(
        dataset(
            city(
                "city",
                List.of(district("same", List.of(), List.of())),
                List.of(building("same")))),
        "Duplicate name \"same\" (in: city)");
  }

  @Test
  void rejectsInvalidMetrics() {
    final Map<String, Double> nullValue = new HashMap<>();
    nullValue.put("loc", null);

    assertInvalid(datasetWithMetrics(nullValue), "Metric \"loc\" must be a finite number");
    assertInvalid(
        datasetWithMetrics(Map.of("loc", Double.NaN)), "Metric \"loc\" must be a finite number");
    assertInvalid(datasetWithMetrics(Map.of(" ", 1.0)), "Metric names must be non-blank");
  }

  private static void assertInvalid(final GenericDatasetRequest request, final String message) {
    final BadRequestException exception =
        assertThrows(BadRequestException.class, () -> GenericDatasetValidator.validate(request));
    assertTrue(
        exception.getMessage().contains(message),
        () -> "Unexpected message: " + exception.getMessage());
  }

  private static GenericDatasetRequest dataset(final GenericCityRequest... cities) {
    return new GenericDatasetRequest(List.of(cities));
  }

  private static GenericDatasetRequest datasetWithMetrics(final Map<String, Double> metrics) {
    return dataset(
        city("city", List.of(), List.of(new GenericBuildingRequest("building", metrics))));
  }

  private static GenericCityRequest city(
      final String name,
      final List<GenericDistrictRequest> districts,
      final List<GenericBuildingRequest> buildings) {
    return new GenericCityRequest(name, districts, buildings);
  }

  private static GenericDistrictRequest district(
      final String name,
      final List<GenericDistrictRequest> districts,
      final List<GenericBuildingRequest> buildings) {
    return new GenericDistrictRequest(name, districts, buildings);
  }

  private static GenericBuildingRequest building(final String name) {
    return new GenericBuildingRequest(name, null);
  }
}
