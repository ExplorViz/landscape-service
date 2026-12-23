package net.explorviz.landscape.repository;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.rename.LandscapeRenames;

final class LandscapeIdMapBuilder {

  private LandscapeIdMapBuilder() {}

  static Map<String, String> build(final FlatLandscapeDto first, final FlatLandscapeDto second) {
    return build(first, second, LandscapeRenames.NONE);
  }

  /**
   * Maps the ids of both landscapes to the ids of the merged landscape. A renamed node of the first
   * landscape is mapped to the id of the node it was renamed to.
   */
  static Map<String, String> build(
      final FlatLandscapeDto first, final FlatLandscapeDto second, final LandscapeRenames renames) {

    final Map<String, String> idMap = new HashMap<>();
    populateIdMap(first.cities(), second.cities(), idMap, Map.of());
    populateIdMap(first.districts(), second.districts(), idMap, renames.districtFqns());
    populateIdMap(first.buildings(), second.buildings(), idMap, renames.buildingFqns());
    return idMap;
  }

  private static <T> void populateIdMap(
      final Map<String, T> firstMap,
      final Map<String, T> secondMap,
      final Map<String, String> idMap,
      final Map<String, String> renamedFqns) {
    registerCanonicalIds(firstMap, idMap);
    registerCanonicalIds(secondMap, idMap);

    final Map<String, T> firstByFqn = indexByFqn(firstMap.values());
    final Map<String, T> secondByFqn = indexByFqn(secondMap.values());

    final Set<String> allFqns = new HashSet<>(firstByFqn.keySet());
    allFqns.addAll(secondByFqn.keySet());

    for (final String fqn : allFqns) {
      final T firstNode = firstByFqn.get(fqn);
      final T secondNode =
          secondByFqn.containsKey(fqn) || firstNode == null
              ? secondByFqn.get(fqn)
              : renamedCounterpart(fqn, firstByFqn, secondByFqn, renamedFqns);

      final String mergedId =
          secondNode != null
              ? LandscapeNodeMetadata.getId(secondNode)
              : LandscapeNodeMetadata.getId(firstNode);
      if (firstNode != null) {
        idMap.put(LandscapeNodeMetadata.getId(firstNode), mergedId);
      }
      if (secondNode != null) {
        idMap.put(LandscapeNodeMetadata.getId(secondNode), mergedId);
      }
    }
  }

  /** The node of the second landscape that the first landscape's node at {@code fqn} became. */
  private static <T> T renamedCounterpart(
      final String fqn,
      final Map<String, T> firstByFqn,
      final Map<String, T> secondByFqn,
      final Map<String, String> renamedFqns) {
    final String newFqn = renamedFqns.get(fqn);
    return newFqn == null || firstByFqn.containsKey(newFqn) ? null : secondByFqn.get(newFqn);
  }

  private static <T> void registerCanonicalIds(
      final Map<String, T> sourceMap, final Map<String, String> idMap) {
    sourceMap.values().stream()
        .collect(Collectors.groupingBy(LandscapeNodeMetadata::getFqn))
        .values()
        .forEach(
            group -> {
              final T canonical =
                  group.stream().reduce(LandscapeSameFqnMerger::merge).orElseThrow();
              final String canonicalId = LandscapeNodeMetadata.getId(canonical);
              group.forEach(node -> idMap.put(LandscapeNodeMetadata.getId(node), canonicalId));
            });
  }

  private static <T> Map<String, T> indexByFqn(final Iterable<T> nodes) {
    return java.util.stream.StreamSupport.stream(nodes.spliterator(), false)
        .collect(
            Collectors.toMap(
                LandscapeNodeMetadata::getFqn, Function.identity(), LandscapeSameFqnMerger::merge));
  }
}
