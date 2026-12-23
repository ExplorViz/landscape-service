package net.explorviz.landscape.repository.rename;

import java.util.HashMap;
import java.util.Map;

/**
 * Districts and buildings of the first of two compared commits that have another fully qualified
 * name in the second commit, because they were renamed or moved in between.
 *
 * @param districtFqns fqn of a district in the second commit by its fqn in the first commit
 * @param buildingFqns fqn of a building in the second commit by its fqn in the first commit
 * @param districtOrigins fqn in the first commit of the district that a district of the second
 *     commit came from, by its fqn in the second commit. Besides the renamed districts, these are
 *     the other parts of districts that were split, so several districts can have the same origin
 */
public record LandscapeRenames(
    Map<String, String> districtFqns,
    Map<String, String> buildingFqns,
    Map<String, String> districtOrigins) {

  public static final LandscapeRenames NONE = new LandscapeRenames(Map.of(), Map.of(), Map.of());

  public LandscapeRenames {
    districtFqns = Map.copyOf(districtFqns);
    buildingFqns = Map.copyOf(buildingFqns);
    districtOrigins = Map.copyOf(districtOrigins);
  }

  /** Creates the renames from the origins of the districts and the ones that were split off. */
  static LandscapeRenames of(
      final Map<String, String> districtFqns,
      final Map<String, String> buildingFqns,
      final Map<String, String> splitOffOrigins) {
    final Map<String, String> origins = new HashMap<>(splitOffOrigins);
    districtFqns.forEach((oldFqn, newFqn) -> origins.put(newFqn, oldFqn));
    return new LandscapeRenames(districtFqns, buildingFqns, origins);
  }

  /** The fqn that the district with the given fqn in the second commit had in the first one. */
  public String previousDistrictFqn(final String fqn) {
    return fqn == null ? null : districtOrigins.getOrDefault(fqn, fqn);
  }
}
