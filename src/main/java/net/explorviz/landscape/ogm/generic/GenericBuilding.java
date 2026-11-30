package net.explorviz.landscape.ogm.generic;

import java.util.HashMap;
import java.util.Map;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;
import org.neo4j.ogm.annotation.Properties;

/**
 * Leaf of a {@link GenericDataset}, contained in a {@link GenericCity} or a {@link
 * GenericDistrict}. Carries arbitrary numeric metrics, which are stored the same way as the metrics
 * of a {@link net.explorviz.landscape.ogm.FileRevision} (one {@code metrics.<name>} property each).
 */
@NodeEntity
public class GenericBuilding {

  @Id @GeneratedValue private Long id;

  private String name;

  @Properties private final Map<String, Double> metrics = new HashMap<>();

  public GenericBuilding() {
    // Empty constructor required by Neo4j OGM
  }

  public GenericBuilding(final String name, final Map<String, Double> metrics) {
    this.name = name;
    this.metrics.putAll(metrics);
  }

  public Long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public Map<String, Double> getMetrics() {
    return Map.copyOf(metrics);
  }
}
