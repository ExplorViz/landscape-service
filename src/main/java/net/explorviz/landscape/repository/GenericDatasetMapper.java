package net.explorviz.landscape.repository;

import net.explorviz.landscape.api.v3.model.generic.GenericBuildingRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericCityRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericDatasetRequest;
import net.explorviz.landscape.api.v3.model.generic.GenericDistrictRequest;
import net.explorviz.landscape.ogm.generic.GenericBuilding;
import net.explorviz.landscape.ogm.generic.GenericCity;
import net.explorviz.landscape.ogm.generic.GenericDataset;
import net.explorviz.landscape.ogm.generic.GenericDistrict;

/** Static mapper class for converting an uploaded generic dataset into its graph entities. */
public final class GenericDatasetMapper {

  private GenericDatasetMapper() {}

  /**
   * Builds the not yet persisted entity tree for a validated request.
   *
   * @param datasetName Name under which the dataset is stored
   * @param request The validated request body
   */
  public static GenericDataset toEntity(
      final String datasetName, final GenericDatasetRequest request) {

    final GenericDataset dataset = new GenericDataset(datasetName);
    for (final GenericCityRequest cityRequest : request.cities()) {
      final GenericCity city = new GenericCity(cityRequest.name());
      cityRequest.districts().forEach(district -> city.addDistrict(toEntity(district)));
      cityRequest.buildings().forEach(building -> city.addBuilding(toEntity(building)));
      dataset.addCity(city);
    }
    return dataset;
  }

  private static GenericDistrict toEntity(final GenericDistrictRequest request) {
    final GenericDistrict district = new GenericDistrict(request.name());
    request.districts().forEach(child -> district.addDistrict(toEntity(child)));
    request.buildings().forEach(building -> district.addBuilding(toEntity(building)));
    return district;
  }

  private static GenericBuilding toEntity(final GenericBuildingRequest request) {
    return new GenericBuilding(request.name(), request.metrics());
  }
}
