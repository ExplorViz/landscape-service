package net.explorviz.landscape.ogm.generic;

import java.util.ArrayList;
import java.util.List;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;
import org.neo4j.ogm.annotation.Relationship;

/**
 * Purely organizational unit within a {@link GenericCity}. Districts can be nested arbitrarily deep
 * and are uniquely identified within their parent by their name.
 */
@NodeEntity
public class GenericDistrict {

  @Id @GeneratedValue private Long id;

  private String name;

  @Relationship(type = "CONTAINS", direction = Relationship.Direction.OUTGOING)
  private final List<GenericDistrict> districts = new ArrayList<>();

  @Relationship(type = "CONTAINS", direction = Relationship.Direction.OUTGOING)
  private final List<GenericBuilding> buildings = new ArrayList<>();

  public GenericDistrict() {
    // Empty constructor required by Neo4j OGM
  }

  public GenericDistrict(final String name) {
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
