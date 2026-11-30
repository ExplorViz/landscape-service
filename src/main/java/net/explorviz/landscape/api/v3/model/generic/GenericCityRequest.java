package net.explorviz.landscape.api.v3.model.generic;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.List;

/**
 * A city of a {@link GenericDatasetRequest}.
 *
 * @param name Non-blank name of the city
 * @param districts Optional top-level districts of the city
 * @param buildings Optional buildings located directly in the city
 */
@RegisterForReflection
public record GenericCityRequest(
    String name, List<GenericDistrictRequest> districts, List<GenericBuildingRequest> buildings) {

  public GenericCityRequest {
    districts = districts == null ? List.of() : districts;
    buildings = buildings == null ? List.of() : buildings;
  }
}
