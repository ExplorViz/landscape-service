package net.explorviz.landscape.repository.rename;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.LandscapeSameFqnMerger;

/**
 * Detects the districts and buildings that were renamed or moved between two commits, so that a
 * comparison can show them once, under their new name, instead of as one removed and one added
 * node.
 *
 * <p>Buildings are paired by the renames a {@link BuildingRenameResolver} knows of, which also
 * covers files that were moved and changed. Only if it is unknown which files were renamed,
 * buildings are paired if their contents are identical and no other building of either side has the
 * same contents. Otherwise, a new file would be taken for an unrelated removed one with the same
 * boilerplate, such as a {@code .gitignore}.
 *
 * <p>Directories are not tracked by git, so renamed districts are derived from the renamed
 * buildings: each of them votes, for each district of its new path, for the corresponding district
 * of its old path, see {@link #alignDistricts}. A new district is paired with an old one if
 *
 * <ul>
 *   <li>the old district no longer exists and the new one did not exist before, and
 *   <li>more than half of the buildings that were moved into the new district came from the old
 *       one.
 * </ul>
 *
 * <p>Districts within a pair that have the same name on both sides are paired as well, regardless
 * of the buildings in them: they are the same directory, just as if their parent was not renamed.
 *
 * <p>An old district that was split is paired with the new district that got most of its buildings.
 * The other parts are not merged with it, but have it as their origin, so that they are shown as
 * moved, too. This also applies to a part of a district that still exists if the part kept its
 * name, such as the tests of a module that were moved to another one, or if it got most of the
 * buildings. A part has to consist mostly of moved buildings; otherwise, it is a new district that
 * some buildings were moved into.
 *
 * <p>Every other district counts as added or removed, and the buildings in it are renamed one by
 * one.
 */
public final class LandscapeRenameDetector {

  private static final String SEPARATOR = "/";

  private LandscapeRenameDetector() {}

  public static LandscapeRenames detect(
      final FlatLandscapeDto first,
      final FlatLandscapeDto second,
      final BuildingRenameResolver resolver) {

    final Map<String, BuildingDto> firstBuildings = indexByFqn(first.buildings().values());
    final Map<String, BuildingDto> secondBuildings = indexByFqn(second.buildings().values());

    final Map<String, BuildingDto> removed = onlyIn(firstBuildings, secondBuildings.keySet());
    final Map<String, BuildingDto> added = onlyIn(secondBuildings, firstBuildings.keySet());
    if (removed.isEmpty() || added.isEmpty()) {
      return LandscapeRenames.NONE;
    }

    final Map<String, String> buildingFqns = new LinkedHashMap<>();
    resolver
        .resolve(removed.values(), added.values())
        .ifPresentOrElse(
            renamedIds -> pairResolvedBuildings(removed, added, renamedIds, buildingFqns),
            () -> pairIdenticalBuildings(removed, added, buildingFqns));
    if (buildingFqns.isEmpty()) {
      return LandscapeRenames.NONE;
    }

    final Set<String> firstDistricts = districtFqns(first);
    final Set<String> secondDistricts = districtFqns(second);
    final Set<String> removedDistricts = new HashSet<>(firstDistricts);
    removedDistricts.removeAll(secondDistricts);
    final Set<String> addedDistricts = new HashSet<>(secondDistricts);
    addedDistricts.removeAll(firstDistricts);

    final Map<String, String> districtFqns =
        pairDistricts(buildingFqns, removedDistricts, addedDistricts);
    return LandscapeRenames.of(
        districtFqns,
        buildingFqns,
        originsOfSplitOffDistricts(
            districtFqns,
            majorityVotes(buildingFqns, firstDistricts, addedDistricts),
            removedDistricts,
            buildingCounts(firstBuildings.keySet()),
            buildingCounts(secondBuildings.keySet())));
  }

  private static void pairResolvedBuildings(
      final Map<String, BuildingDto> removed,
      final Map<String, BuildingDto> added,
      final Map<String, String> resolvedIds,
      final Map<String, String> buildingFqns) {
    final Map<String, String> removedFqnById = fqnById(removed.values());
    final Map<String, String> addedFqnById = fqnById(added.values());
    final Set<String> claimed = new HashSet<>();

    // sorted for a deterministic result should several files claim the same new file
    resolvedIds.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(
            rename -> {
              final String oldFqn = removedFqnById.get(rename.getKey());
              final String newFqn = addedFqnById.get(rename.getValue());
              if (oldFqn != null
                  && newFqn != null
                  && !buildingFqns.containsKey(oldFqn)
                  && claimed.add(newFqn)) {
                buildingFqns.put(oldFqn, newFqn);
              }
            });
  }

  private static void pairIdenticalBuildings(
      final Map<String, BuildingDto> removed,
      final Map<String, BuildingDto> added,
      final Map<String, String> buildingFqns) {
    final Map<String, List<String>> removedByHash = fqnsByHash(removed.values());
    final Map<String, List<String>> addedByHash = fqnsByHash(added.values());
    removedByHash.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(
            entry -> {
              final List<String> addedFqns = addedByHash.get(entry.getKey());
              // Files with common contents, such as empty files, cannot be told apart.
              if (entry.getValue().size() == 1 && addedFqns != null && addedFqns.size() == 1) {
                buildingFqns.put(entry.getValue().get(0), addedFqns.get(0));
              }
            });
  }

  private static Map<String, String> pairDistricts(
      final Map<String, String> buildingFqns,
      final Set<String> removedDistricts,
      final Set<String> addedDistricts) {
    if (removedDistricts.isEmpty() || addedDistricts.isEmpty()) {
      return Map.of();
    }

    final Map<String, Set<String>> addedByParent = new HashMap<>();
    for (final String district : addedDistricts) {
      final String parent = parentOf(district);
      if (parent != null) {
        addedByParent.computeIfAbsent(parent, fqn -> new HashSet<>()).add(district);
      }
    }

    final Map<String, String> oldFqnByNewFqn = new HashMap<>();
    // the old districts that can still be paired
    final Set<String> unpaired = new HashSet<>(removedDistricts);
    for (final Vote vote : majorityVotes(buildingFqns, removedDistricts, addedDistricts)) {
      if (!oldFqnByNewFqn.containsKey(vote.newDistrict())
          && unpaired.contains(vote.oldDistrict())) {
        pairWithSubdistricts(
            vote.oldDistrict(), vote.newDistrict(), addedByParent, unpaired, oldFqnByNewFqn);
      }
    }

    final Map<String, String> districtFqns = new HashMap<>();
    oldFqnByNewFqn.forEach((newFqn, oldFqn) -> districtFqns.put(oldFqn, newFqn));
    return districtFqns;
  }

  /** The origins of the new districts that are part of a split district, but not its partner. */
  private static Map<String, String> originsOfSplitOffDistricts(
      final Map<String, String> districtFqns,
      final List<Vote> majorities,
      final Set<String> removedDistricts,
      final Map<String, Integer> firstBuildingCounts,
      final Map<String, Integer> secondBuildingCounts) {
    final Map<String, String> origins = new HashMap<>();
    districtFqns.forEach((oldFqn, newFqn) -> origins.put(newFqn, oldFqn));
    final Map<String, String> splitOff = new HashMap<>();
    for (final Vote vote : majorities) {
      final String oldFqn = vote.oldDistrict();
      final String newFqn = vote.newDistrict();
      if (origins.containsKey(newFqn)) {
        continue;
      }
      final boolean sameName = nameOf(oldFqn).equals(nameOf(newFqn));
      final String parent = parentOf(newFqn);
      final boolean movedAlong =
          sameName && origins.containsKey(parent) && origins.get(parent).equals(parentOf(oldFqn));
      final boolean isPartOfOrigin =
          (sameName
                  || removedDistricts.contains(oldFqn)
                  || vote.count() * 2 > firstBuildingCounts.getOrDefault(oldFqn, 0))
              && vote.count() * 2 > secondBuildingCounts.get(newFqn);
      if (movedAlong || isPartOfOrigin) {
        origins.put(newFqn, oldFqn);
        splitOff.put(newFqn, oldFqn);
      }
    }
    // A district within which another one kept its path came from there as well, even if most of
    // its buildings are new.
    for (final Vote vote : majorities) {
      if (!origins.containsKey(vote.newDistrict()) && containsDistrictWithSamePath(vote, origins)) {
        splitOff.put(vote.newDistrict(), vote.oldDistrict());
      }
    }
    return splitOff;
  }

  /** Whether the districts have the same name and a pair with the same path within them. */
  private static boolean containsDistrictWithSamePath(
      final Vote vote, final Map<String, String> origins) {
    final String newPrefix = vote.newDistrict() + SEPARATOR;
    return nameOf(vote.oldDistrict()).equals(nameOf(vote.newDistrict()))
        && origins.entrySet().stream()
            .anyMatch(
                origin ->
                    origin.getKey().startsWith(newPrefix)
                        && origin
                            .getValue()
                            .equals(
                                vote.oldDistrict()
                                    + SEPARATOR
                                    + origin.getKey().substring(newPrefix.length())));
  }

  /** The number of buildings in each district, including those in the districts within it. */
  private static Map<String, Integer> buildingCounts(final Set<String> buildingFqns) {
    final Map<String, Integer> counts = new HashMap<>();
    for (final String fqn : buildingFqns) {
      for (String district = parentOf(fqn); district != null; district = parentOf(district)) {
        counts.merge(district, 1, Integer::sum);
      }
    }
    return counts;
  }

  /** Pairs two districts and, recursively, the districts of the same name within them. */
  private static void pairWithSubdistricts(
      final String oldDistrict,
      final String newDistrict,
      final Map<String, Set<String>> addedByParent,
      final Set<String> unpaired,
      final Map<String, String> oldFqnByNewFqn) {
    unpaired.remove(oldDistrict);
    oldFqnByNewFqn.put(newDistrict, oldDistrict);
    for (final String newChild : addedByParent.getOrDefault(newDistrict, Set.of())) {
      final String oldChild = oldDistrict + SEPARATOR + nameOf(newChild);
      if (unpaired.contains(oldChild) && !oldFqnByNewFqn.containsKey(newChild)) {
        pairWithSubdistricts(oldChild, newChild, addedByParent, unpaired, oldFqnByNewFqn);
      }
    }
  }

  /**
   * The old district that most of the buildings moved into a new district came from, for each new
   * district that has one. Sorted by the number of these buildings, then by depth. As a district
   * has at least as many of them as the districts within it, it comes before those.
   */
  private static List<Vote> majorityVotes(
      final Map<String, String> buildingFqns,
      final Set<String> oldDistricts,
      final Set<String> addedDistricts) {
    final Map<String, Integer> movedInto = new HashMap<>();
    final Map<String, Map<String, Integer>> votes = new HashMap<>();
    buildingFqns.forEach(
        (oldFqn, newFqn) -> {
          final Map<String, String> aligned = alignDistricts(oldFqn, newFqn);
          for (String district = parentOf(newFqn);
              district != null;
              district = parentOf(district)) {
            if (addedDistricts.contains(district)) {
              movedInto.merge(district, 1, Integer::sum);
              final String oldDistrict = aligned.get(district);
              if (oldDistrict != null && oldDistricts.contains(oldDistrict)) {
                votes
                    .computeIfAbsent(district, fqn -> new HashMap<>())
                    .merge(oldDistrict, 1, Integer::sum);
              }
            }
          }
        });

    final List<Vote> majorities = new ArrayList<>();
    votes.forEach(
        (newDistrict, candidates) ->
            candidates.forEach(
                (oldDistrict, count) -> {
                  if (count * 2 > movedInto.get(newDistrict)) {
                    majorities.add(new Vote(oldDistrict, newDistrict, count));
                  }
                }));
    majorities.sort(
        Comparator.comparingInt(Vote::count)
            .reversed()
            .thenComparingInt(vote -> vote.newDistrict().split(SEPARATOR).length)
            .thenComparing(Vote::newDistrict));
    return majorities;
  }

  /**
   * Finds out which district of the old path of a building each district of its new path
   * corresponds to, by turning one path into the other with as few added, removed and renamed
   * directories as possible. Districts of the same name are thus aligned even if the move changed
   * the depth of the path. If there are several ways, the districts closest to the building are
   * aligned with each other.
   *
   * @return districts of the old path by the district of the new path, without added directories
   */
  private static Map<String, String> alignDistricts(final String oldFqn, final String newFqn) {
    final List<String> oldPath = districtsAround(oldFqn);
    final List<String> newPath = districtsAround(newFqn);
    final int[][] edits = new int[oldPath.size() + 1][newPath.size() + 1];
    for (int i = 0; i <= oldPath.size(); i++) {
      for (int j = 0; j <= newPath.size(); j++) {
        if (i == 0 || j == 0) {
          edits[i][j] = i + j;
        } else {
          edits[i][j] =
              Math.min(
                  edits[i - 1][j - 1] + renameCost(oldPath.get(i - 1), newPath.get(j - 1)),
                  1 + Math.min(edits[i - 1][j], edits[i][j - 1]));
        }
      }
    }

    final Map<String, String> aligned = new HashMap<>();
    int i = oldPath.size();
    int j = newPath.size();
    while (i > 0 && j > 0) {
      final String oldDistrict = oldPath.get(i - 1);
      final String newDistrict = newPath.get(j - 1);
      if (edits[i][j] == edits[i - 1][j - 1] + renameCost(oldDistrict, newDistrict)) {
        aligned.put(newDistrict, oldDistrict);
        i--;
        j--;
      } else if (edits[i][j] == edits[i - 1][j] + 1) {
        i--;
      } else {
        j--;
      }
    }
    return aligned;
  }

  private static int renameCost(final String oldDistrict, final String newDistrict) {
    return nameOf(oldDistrict).equals(nameOf(newDistrict)) ? 0 : 1;
  }

  /** The districts that contain the building with the given fqn, starting at the top level. */
  private static List<String> districtsAround(final String fqn) {
    final List<String> districts = new ArrayList<>();
    for (String district = parentOf(fqn); district != null; district = parentOf(district)) {
      districts.add(0, district);
    }
    return districts;
  }

  private record Vote(String oldDistrict, String newDistrict, int count) {}

  /** The fqn of the district that contains the node with the given fqn; null at the top level. */
  public static String parentOf(final String fqn) {
    final int separator = fqn.lastIndexOf(SEPARATOR);
    return separator < 0 ? null : fqn.substring(0, separator);
  }

  /** The last segment of a fqn, i.e. the name of the node in its district. */
  public static String nameOf(final String fqn) {
    return fqn.substring(fqn.lastIndexOf(SEPARATOR) + 1);
  }

  private static Map<String, BuildingDto> indexByFqn(final Collection<BuildingDto> buildings) {
    return buildings.stream()
        .filter(building -> building.flatBaseModel().fqn() != null)
        .collect(
            Collectors.toMap(
                building -> building.flatBaseModel().fqn(),
                Function.identity(),
                LandscapeSameFqnMerger::merge));
  }

  private static Map<String, BuildingDto> onlyIn(
      final Map<String, BuildingDto> buildings, final Set<String> otherFqns) {
    final Map<String, BuildingDto> result = new HashMap<>(buildings);
    result.keySet().removeAll(otherFqns);
    return result;
  }

  private static Map<String, String> fqnById(final Collection<BuildingDto> buildings) {
    final Map<String, String> result = new HashMap<>();
    buildings.forEach(
        building -> result.put(building.flatBaseModel().id(), building.flatBaseModel().fqn()));
    return result;
  }

  private static Map<String, List<String>> fqnsByHash(final Collection<BuildingDto> buildings) {
    return buildings.stream()
        .filter(building -> building.fileHash() != null)
        .collect(
            Collectors.groupingBy(
                BuildingDto::fileHash,
                Collectors.mapping(
                    building -> building.flatBaseModel().fqn(), Collectors.toList())));
  }

  private static Set<String> districtFqns(final FlatLandscapeDto landscape) {
    return landscape.districts().values().stream()
        .map(district -> district.flatBaseModel().fqn())
        .filter(fqn -> fqn != null)
        .collect(Collectors.toSet());
  }
}
