package net.explorviz.landscape.ogm.generic;

import java.util.ArrayList;
import java.util.List;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;
import org.neo4j.ogm.annotation.Relationship;

/**
 * Top-level unit of a {@link GenericDataset}. A city is uniquely identified within its dataset by
 * its name and contains {@link GenericDistrict}s and {@link GenericBuilding}s.
 */
@NodeEntity
public class GenericCity {

  @Id @GeneratedValue private Long id;

  private String name;

  @Relationship(type = "CONTAINS", direction = Relationship.Direction.OUTGOING)
  private final List<GenericDistrict> districts = new ArrayList<>();

  @Relationship(type = "CONTAINS", direction = Relationship.Direction.OUTGOING)
  private final List<GenericBuilding> buildings = new ArrayList<>();

  public GenericCity() {
    // Empty constructor required by Neo4j OGM
  }

  public GenericCity(final String name) {
    this.name = name;
  }

  public Long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public List<GenericDistrict> getDistricts() {
    return List.copyOf(districts);
  }

  public void addDistrict(final GenericDistrict district) {
    districts.add(district);
  }

  public List<GenericBuilding> getBuildings() {
    return List.copyOf(buildings);
  }

  public void addBuilding(final GenericBuilding building) {
    buildings.add(building);
  }
}
