package net.explorviz.landscape.api.v3;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import net.explorviz.landscape.api.v3.model.generic.GenericDatasetRequest;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.GenericDatasetMapper;
import net.explorviz.landscape.repository.GenericStructureRepository;
import org.jboss.resteasy.reactive.RestPath;
import org.neo4j.ogm.session.SessionFactory;

/**
 * Contains endpoints concerning generic structure data, i.e. cities, districts and buildings that
 * are uploaded directly instead of being derived from runtime or evolution analysis. The data is
 * organized in named datasets.
 */
@Path("/v3/landscapes/{landscapeToken}/structure/generic")
public class GenericStructureResource {

  private static final String DATASET_NOT_FOUND = "Generic dataset not found in landscape";

  @Inject SessionFactory sessionFactory;

  @Inject GenericStructureRepository genericStructureRepository;

  /** Retrieve the names of all generic datasets of a landscape. */
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  public List<String> getDatasetNames(@RestPath final String landscapeToken) {
    return genericStructureRepository.findDatasetNames(
        sessionFactory.openSession(), landscapeToken);
  }

  /** Retrieve the structure data of a generic dataset. */
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/{datasetName}")
  public FlatLandscapeDto getDataset(
      @RestPath final String landscapeToken, @RestPath final String datasetName) {
    return genericStructureRepository
        .fetchFlatLandscape(sessionFactory.openSession(), landscapeToken, datasetName)
        .orElseThrow(() -> new NotFoundException(DATASET_NOT_FOUND));
  }

  /**
   * Upload a generic dataset. The dataset is created if the landscape has none of that name and
   * replaced as a whole otherwise, which makes repeated uploads idempotent.
   */
  @PUT
  @Consumes(MediaType.APPLICATION_JSON)
  @Path("/{datasetName}")
  public void putDataset(
      @RestPath final String landscapeToken,
      @RestPath final String datasetName,
      final GenericDatasetRequest request) {
    if (datasetName.isBlank()) {
      throw new BadRequestException("Dataset name must be non-blank");
    }
    GenericDatasetValidator.validate(request);

    genericStructureRepository.replaceDataset(
        sessionFactory.openSession(),
        landscapeToken,
        GenericDatasetMapper.toEntity(datasetName, request));
  }

  /** Delete a generic dataset including all of its cities, districts and buildings. */
  @DELETE
  @Path("/{datasetName}")
  public void deleteDataset(
      @RestPath final String landscapeToken, @RestPath final String datasetName) {
    final boolean existed =
        genericStructureRepository.deleteDataset(
            sessionFactory.openSession(), landscapeToken, datasetName);
    if (!existed) {
      throw new NotFoundException(DATASET_NOT_FOUND);
    }
  }
}
