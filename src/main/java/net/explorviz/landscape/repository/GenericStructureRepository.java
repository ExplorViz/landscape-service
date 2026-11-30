package net.explorviz.landscape.repository;

import io.opentelemetry.instrumentation.annotations.WithSpan;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.explorviz.landscape.api.v3.model.TypeOfAnalysis;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.ogm.generic.GenericDataset;
import org.neo4j.ogm.model.Result;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.transaction.Transaction;

/** Persists and reads generic datasets, i.e. uploaded cities, districts and buildings. */
@ApplicationScoped
public class GenericStructureRepository {

  private static final String PARAM_TOKEN_ID = "tokenId";
  private static final String PARAM_DATASET_NAME = "datasetName";

  @Inject LandscapeRepository landscapeRepository;

  /**
   * Stores the given dataset in the landscape, replacing a dataset of the same name if one exists.
   * The landscape is created if it does not exist yet. Removal of the previous content and creation
   * of the new content happen in a single transaction, so readers never observe a partial dataset.
   */
  @WithSpan
  public void replaceDataset(
      final Session session, final String landscapeToken, final GenericDataset dataset) {

    try (Transaction tx = session.beginTransaction()) {
      // Must run before any entity is loaded, as write queries clear the session.
      deleteDatasetNodes(session, landscapeToken, dataset.getName());

      dataset.setLandscape(landscapeRepository.getOrCreateLandscape(session, landscapeToken));
      session.save(dataset);
      tx.commit();
    }
  }

  /**
   * Deletes the dataset of the given name including all of its content.
   *
   * @return whether such a dataset existed
   */
  @WithSpan
  public boolean deleteDataset(
      final Session session, final String landscapeToken, final String datasetName) {

    try (Transaction tx = session.beginTransaction()) {
      final boolean existed = deleteDatasetNodes(session, landscapeToken, datasetName);
      tx.commit();
      return existed;
    }
  }

  /** Lists the names of all generic datasets of the landscape in alphabetical order. */
  @WithSpan
  public List<String> findDatasetNames(final Session session, final String landscapeToken) {
    final Result result =
        session.query(
            """
            MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(dataset:GenericDataset)
            RETURN dataset.name AS name
            ORDER BY name
            """,
            Map.of(PARAM_TOKEN_ID, landscapeToken));

    final List<String> names = new ArrayList<>();
    result.forEach(row -> names.add((String) row.get("name")));
    return names;
  }

  /**
   * Reads a dataset as a flat landscape.
   *
   * @return the flat landscape, or an empty optional if the landscape has no dataset of that name
   */
  @WithSpan
  public Optional<FlatLandscapeDto> fetchFlatLandscape(
      final Session session, final String landscapeToken, final String datasetName) {

    final Map<String, Object> params =
        Map.of(PARAM_TOKEN_ID, landscapeToken, PARAM_DATASET_NAME, datasetName);

    // Children are not projected; the mapper derives them from the parent references.
    final Result result =
        session.query(
            """
            MATCH (:Landscape {tokenId: $tokenId})
              -[:CONTAINS]->(:GenericDataset {name: $datasetName})
              -[:CONTAINS]->(city:GenericCity)
            MATCH p = (city)-[:CONTAINS]->*(n)
            WITH city, n, nodes(p) AS pathNodes
            RETURN
              id(n) AS id,
              labels(n) AS labels,
              properties(n) AS properties,
              n.name AS name,
              string.join([node IN pathNodes[1..] | node.name], "/") AS fqn,
              id(city) AS cityId,
              id(pathNodes[-2]) AS parentId
            """,
            params);

    final FlatLandscapeDto landscape =
        StructureMapper.buildFlatLandscape(landscapeToken, result, TypeOfAnalysis.GENERIC);

    // A dataset without cities yields no rows, just like a dataset that does not exist.
    if (landscape.cities().isEmpty() && !datasetExists(session, params)) {
      return Optional.empty();
    }
    return Optional.of(landscape);
  }

  private boolean datasetExists(final Session session, final Map<String, Object> params) {
    return Boolean.TRUE.equals(
        session.queryForObject(
            Boolean.class,
            """
            RETURN EXISTS {
              MATCH (:Landscape {tokenId: $tokenId})
                -[:CONTAINS]->(:GenericDataset {name: $datasetName})
            } AS datasetExists
            """,
            params));
  }

  private boolean deleteDatasetNodes(
      final Session session, final String landscapeToken, final String datasetName) {

    final Result result =
        session.query(
            """
            MATCH (:Landscape {tokenId: $tokenId})
              -[:CONTAINS]->(dataset:GenericDataset {name: $datasetName})
            MATCH (dataset)-[:CONTAINS]->*(n)
            DETACH DELETE n
            """,
            Map.of(PARAM_TOKEN_ID, landscapeToken, PARAM_DATASET_NAME, datasetName));

    return result.queryStatistics().getNodesDeleted() > 0;
  }
}
