package net.explorviz.landscape.api.v3.model.generic;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.Map;

/**
 * A building of a {@link GenericCityRequest} or {@link GenericDistrictRequest}.
 *
 * @param name Non-blank name of the building
 * @param metrics Optional numeric metrics of the building, keyed by metric name
 */
@RegisterForReflection
public record GenericBuildingRequest(String name, Map<String, Double> metrics) {

  public GenericBuildingRequest {
    metrics = metrics == null ? Map.of() : metrics;
  }
}
