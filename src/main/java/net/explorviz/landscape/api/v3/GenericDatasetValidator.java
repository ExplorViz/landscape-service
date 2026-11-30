package net.explorviz.landscape.api.v3;

import jakarta.ws.rs.BadRequestException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.generic.GenericBuildingRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericCityRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericDatasetRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericDistrictRequest;

/** Validates {@link GenericDatasetRequest} bodies for {@link GenericStructureResource}. */
final class GenericDatasetValidator {

  private static final String PATH_SEPARATOR = "/";

  private GenericDatasetValidator() {}

  static void validate(final GenericDatasetRequest request) {
    if (request == null || request.cities() == null) {
      throw new BadRequestException("Request must contain a cities list");
    }

    final Set<String> seenCityNames = new HashSet<>();
    for (final GenericCityRequest city : request.cities()) {
      if (city == null) {
        throw new BadRequestException("Cities must not be null");
      }
      final String path = requireUniqueName(city.name(), "", seenCityNames);
      validateChildren(path, city.districts(), city.buildings());
    }
  }

  /**
   * Districts and buildings share one namespace within their parent, since a district and a
   * building of the same name would end up with the same fully qualified name.
   */
  private static void validateChildren(
      final String parentPath,
      final List<GenericDistrictRequest> districts,
      final List<GenericBuildingRequest> buildings) {

    final Set<String> seenNames = new HashSet<>();

    for (final GenericBuildingRequest building : buildings) {
      if (building == null) {
        throw new BadRequestException("Buildings must not be null (in: " + parentPath + ")");
      }
      final String path = requireUniqueName(building.name(), parentPath, seenNames);
      validateMetrics(path, building.metrics());
    }

    for (final GenericDistrictRequest district : districts) {
      if (district == null) {
        throw new BadRequestException("Districts must not be null (in: " + parentPath + ")");
      }
      final String path = requireUniqueName(district.name(), parentPath, seenNames);
      validateChildren(path, district.districts(), district.buildings());
    }
  }

  /**
   * Checks the name of an element and returns the path of that element for use in error messages.
   */
  private static String requireUniqueName(
      final String name, final String parentPath, final Set<String> seenSiblingNames) {

    final String location = parentPath.isEmpty() ? "dataset" : parentPath;
    if (name == null || name.isBlank()) {
      throw new BadRequestException("Names must be non-blank (in: " + location + ")");
    }
    if (!seenSiblingNames.add(name)) {
      throw new BadRequestException("Duplicate name \"" + name + "\" (in: " + location + ")");
    }
    return parentPath.isEmpty() ? name : parentPath + PATH_SEPARATOR + name;
  }

  private static void validateMetrics(
      final String buildingPath, final Map<String, Double> metrics) {
    metrics.forEach(
        (metricName, value) -> {
          if (metricName == null || metricName.isBlank()) {
            throw new BadRequestException(
                "Metric names must be non-blank (building: " + buildingPath + ")");
          }
          if (value == null || !Double.isFinite(value)) {
            throw new BadRequestException(
                "Metric \""
                    + metricName
                    + "\" must be a finite number (building: "
                    + buildingPath
                    + ")");
          }
        });
  }
}
