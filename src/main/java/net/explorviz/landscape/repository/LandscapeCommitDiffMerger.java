package net.explorviz.landscape.repository;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.api.v3.model.landscape.CityDto;
import net.explorviz.landscape.api.v3.model.landscape.DistrictDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.rename.LandscapeRenameDetector;
import net.explorviz.landscape.repository.rename.LandscapeRenames;

final class LandscapeCommitDiffMerger {

  private LandscapeCommitDiffMerger() {}

  static FlatLandscapeDto merge(
      final String token,
      final FlatLandscapeDto first,
      final FlatLandscapeDto second,
      final Map<String, String> idMap) {
    return merge(token, first, second, idMap, LandscapeRenames.NONE);
  }

  /**
   * Merges both landscapes. A renamed node is merged with the node it was renamed to and is only
   * part of the result under its new name.
   */
  static FlatLandscapeDto merge(
      final String token,
      final FlatLandscapeDto first,
      final FlatLandscapeDto second,
      final Map<String, String> idMap,
      final LandscapeRenames renames) {

    final Map<String, CityDto> cities = new HashMap<>();
    final Map<String, DistrictDto> districts = new HashMap<>();
    final Map<String, BuildingDto> buildings = new HashMap<>();

    mergeNodes(first.cities(), second.cities(), cities, idMap, Map.of(), renames);
    mergeNodes(
        first.districts(), second.districts(), districts, idMap, renames.districtFqns(), renames);
    mergeNodes(
        first.buildings(), second.buildings(), buildings, idMap, renames.buildingFqns(), renames);

    removeAbandonedDistricts(districts, buildings);
    removeChildrenOfOtherParents(cities, districts, buildings);
    return new FlatLandscapeDto(token, cities, districts, buildings);
  }

  /**
   * Removes the districts of the first commit from which every building was moved elsewhere. The
   * buildings are shown at their new place, so there is nothing left to show at the old one.
   */
  private static void removeAbandonedDistricts(
      final Map<String, DistrictDto> districts, final Map<String, BuildingDto> buildings) {
    final Set<String> districtIdsWithBuildings = new HashSet<>();
    for (final BuildingDto building : buildings.values()) {
      String districtId = building.parentDistrictId();
      while (districtId != null && districtIdsWithBuildings.add(districtId)) {
        final DistrictDto district = districts.get(districtId);
        districtId = district == null ? null : district.parentDistrictId();
      }
    }
    districts
        .values()
        .removeIf(
            district ->
                district.flatBaseModel().commitComparison() == CommitComparison.REMOVED
                    && !districtIdsWithBuildings.contains(district.flatBaseModel().id()));
  }

  /**
   * The child lists of a node combine its children in both commits. A node that moved to another
   * parent is part of the comparison only once, under its new parent, so it is removed from the
   * child list of its old parent. Otherwise, the layout reserves space for it there as well.
   */
  private static void removeChildrenOfOtherParents(
      final Map<String, CityDto> cities,
      final Map<String, DistrictDto> districts,
      final Map<String, BuildingDto> buildings) {
    final Map<String, String> parentByDistrictId = new HashMap<>();
    districts.forEach((id, district) -> parentByDistrictId.put(id, district.parentDistrictId()));
    final Map<String, String> parentByBuildingId = new HashMap<>();
    buildings.forEach((id, building) -> parentByBuildingId.put(id, building.parentDistrictId()));

    districts.replaceAll(
        (id, district) ->
            new DistrictDto(
                district.flatBaseModel(),
                district.parentCityId(),
                district.parentDistrictId(),
                childrenOf(id, district.districtIds(), parentByDistrictId),
                childrenOf(id, district.buildingIds(), parentByBuildingId)));
    cities.replaceAll(
        (id, city) ->
            new CityDto(
                city.flatBaseModel(),
                childrenOf(null, city.districtIds(), parentByDistrictId),
                childrenOf(null, city.buildingIds(), parentByBuildingId),
                city.allContainedDistrictIds().stream().filter(districts::containsKey).toList(),
                city.allContainedBuildingIds()));
  }

  /**
   * The ids of {@code childIds} whose parent district is {@code parentId}, null for the top level
   * of a city.
   */
  private static List<String> childrenOf(
      final String parentId, final List<String> childIds, final Map<String, String> parentById) {
    return childIds.stream()
        .filter(
            childId ->
                parentById.containsKey(childId)
                    && Objects.equals(parentId, parentById.get(childId)))
        .toList();
  }

  private static <T> void mergeNodes(
      final Map<String, T> firstMap,
      final Map<String, T> secondMap,
      final Map<String, T> targetMap,
      final Map<String, String> idMap,
      final Map<String, String> renamedFqns,
      final LandscapeRenames renames) {

    final Map<String, T> firstByFqn = indexByFqn(firstMap.values());
    final Map<String, T> secondByFqn = indexByFqn(secondMap.values());

    final Set<String> allFqns = new HashSet<>(firstByFqn.keySet());
    allFqns.addAll(secondByFqn.keySet());

    renamedFqns.forEach(
        (oldFqn, newFqn) -> {
          final T firstNode = firstByFqn.get(oldFqn);
          final T secondNode = secondByFqn.get(newFqn);
          if (firstNode == null
              || secondNode == null
              || secondByFqn.containsKey(oldFqn)
              || firstByFqn.containsKey(newFqn)) {
            return;
          }
          targetMap.put(
              LandscapeNodeMetadata.getId(secondNode),
              withComparison(
                  secondNode,
                  firstNode,
                  comparisonForRenamedPair(firstNode, secondNode, renames),
                  idMap));
          allFqns.remove(oldFqn);
          allFqns.remove(newFqn);
        });

    for (final String fqn : allFqns) {
      final T firstNode = firstByFqn.get(fqn);
      final T secondNode = secondByFqn.get(fqn);
      if (firstNode == null
          && secondNode instanceof DistrictDto
          && renames.districtOrigins().containsKey(fqn)) {
        targetMap.put(
            LandscapeNodeMetadata.getId(secondNode),
            withComparison(
                secondNode,
                null,
                comparisonForMove(renames.previousDistrictFqn(fqn), fqn, renames),
                idMap));
      } else {
        mergeNodePair(firstNode, secondNode, targetMap, idMap);
      }
    }
  }

  private static <T> Map<String, T> indexByFqn(final Iterable<T> nodes) {
    return java.util.stream.StreamSupport.stream(nodes.spliterator(), false)
        .collect(
            Collectors.toMap(
                LandscapeNodeMetadata::getFqn, Function.identity(), LandscapeSameFqnMerger::merge));
  }

  private static <T> void mergeNodePair(
      final T firstNode,
      final T secondNode,
      final Map<String, T> targetMap,
      final Map<String, String> idMap) {
    if (firstNode != null && secondNode != null) {
      final CommitComparison comp = comparisonForPair(firstNode, secondNode);
      targetMap.put(
          LandscapeNodeMetadata.getId(secondNode),
          withComparison(secondNode, firstNode, comp, idMap));
      return;
    }
    if (firstNode != null) {
      targetMap.put(
          LandscapeNodeMetadata.getId(firstNode),
          withComparison(firstNode, null, CommitComparison.REMOVED, idMap));
      return;
    }
    targetMap.put(
        LandscapeNodeMetadata.getId(secondNode),
        withComparison(secondNode, null, CommitComparison.ADDED, idMap));
  }

  @SuppressWarnings("unchecked")
  private static <T> T withComparison(
      final T dto, final T otherDto, final CommitComparison comp, final Map<String, String> idMap) {
    if (dto instanceof CityDto d) {
      return (T) CityCommitDiffApplier.apply(d, (CityDto) otherDto, comp, idMap);
    }
    if (dto instanceof DistrictDto d) {
      return (T) DistrictCommitDiffApplier.apply(d, (DistrictDto) otherDto, comp, idMap);
    }
    if (dto instanceof BuildingDto d) {
      return (T) BuildingCommitDiffApplier.apply(d, (BuildingDto) otherDto, comp, idMap);
    }
    return dto;
  }

  private static <T> CommitComparison comparisonForPair(final T firstNode, final T secondNode) {
    if (firstNode instanceof BuildingDto firstBuilding
        && secondNode instanceof BuildingDto secondBuilding
        && sameBuildingIdentity(firstBuilding, secondBuilding)) {
      return CommitComparison.UNCHANGED;
    }
    return LandscapeNodeMetadata.getId(firstNode).equals(LandscapeNodeMetadata.getId(secondNode))
        ? CommitComparison.UNCHANGED
        : CommitComparison.MODIFIED;
  }

  /**
   * A renamed building whose contents changed is {@link CommitComparison#MODIFIED}. Otherwise a
   * node is {@link CommitComparison#RENAMED} if it got another name or another parent. A node that
   * kept its name and is only part of a renamed district is {@link CommitComparison#UNCHANGED}, as
   * the district already shows the rename.
   */
  private static <T> CommitComparison comparisonForRenamedPair(
      final T firstNode, final T secondNode, final LandscapeRenames renames) {
    if (firstNode instanceof BuildingDto firstBuilding
        && secondNode instanceof BuildingDto secondBuilding
        && !sameBuildingIdentity(firstBuilding, secondBuilding)) {
      return CommitComparison.MODIFIED;
    }
    return comparisonForMove(
        LandscapeNodeMetadata.getFqn(firstNode), LandscapeNodeMetadata.getFqn(secondNode), renames);
  }

  private static CommitComparison comparisonForMove(
      final String oldFqn, final String newFqn, final LandscapeRenames renames) {
    final boolean sameName =
        LandscapeRenameDetector.nameOf(oldFqn).equals(LandscapeRenameDetector.nameOf(newFqn));
    final boolean sameParent =
        Objects.equals(
            LandscapeRenameDetector.parentOf(oldFqn),
            renames.previousDistrictFqn(LandscapeRenameDetector.parentOf(newFqn)));
    return sameName && sameParent ? CommitComparison.UNCHANGED : CommitComparison.RENAMED;
  }

  private static boolean sameBuildingIdentity(
      final BuildingDto firstBuilding, final BuildingDto secondBuilding) {
    if (firstBuilding.flatBaseModel().id().equals(secondBuilding.flatBaseModel().id())) {
      return true;
    }
    final String firstHash = firstBuilding.fileHash();
    final String secondHash = secondBuilding.fileHash();
    return firstHash != null && firstHash.equals(secondHash);
  }
}
