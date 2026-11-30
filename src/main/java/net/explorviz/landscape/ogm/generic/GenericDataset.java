package net.explorviz.landscape.ogm.generic;

import java.util.ArrayList;
import java.util.List;
import net.explorviz.landscape.ogm.Landscape;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;
import org.neo4j.ogm.annotation.Relationship;

/**
 * Root of a named set of generic structure data, i.e. data that neither stems from runtime nor from
 * evolution analysis but is uploaded as-is in the shape of cities, districts and buildings.
 *
 * <p>A dataset is uniquely identified within a {@link Landscape} by its name. All {@link
 * GenericCity} nodes hang off the dataset rather than off the landscape, so that the dataset is the
 * single anchor for replacing, deleting or (in the future) versioning its content.
 */
@NodeEntity
public class GenericDataset {

  @Id @GeneratedValue private Long id;

  private String name;

  @Relationship(type = "CONTAINS", direction = Relationship.Direction.INCOMING)
  private Landscape landscape;

  @Relationship(type = "CONTAINS", direction = Relationship.Direction.OUTGOING)
  private final List<GenericCity> cities = new ArrayList<>();

  public GenericDataset() {
    // Empty constructor required by Neo4j OGM
  }

  public GenericDataset(final String name) {
    this.name = name;
  }

  public Long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public Landscape getLandscape() {
    return landscape;
  }

  public void setLandscape(final Landscape landscape) {
    this.landscape = landscape;
  }

  public List<GenericCity> getCities() {
    return List.copyOf(cities);
  }

  public void addCity(final GenericCity city) {
    cities.add(city);
  }
}
