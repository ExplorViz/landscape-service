package net.explorviz.landscape.api.v3.model.generic;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.List;

/**
 * A district of a {@link GenericCityRequest} or of another district.
 *
 * @param name Non-blank name of the district
 * @param districts Optional sub-districts
 * @param buildings Optional buildings located directly in the district
 */
@RegisterForReflection
public record GenericDistrictRequest(
    String name, List<GenericDistrictRequest> districts, List<GenericBuildingRequest> buildings) {

  public GenericDistrictRequest {
    districts = districts == null ? List.of() : districts;
    buildings = buildings == null ? List.of() : buildings;
  }
}
