package net.explorviz.landscape.repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.StaticDependencyDto;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;

/**
 * Compares the static dependencies of two commits, as shown in the comparison of the commits.
 *
 * <p>A dependency is identified across commits by its type and the paths of its files, as file
 * revisions differ between commits for modified files. A dependency only of the second commit was
 * added, one only of the first commit removed. One of both commits was modified if the
 * relationships between classes or functions it consists of differ, e.g. if a method calls another
 * method of the same class as before.
 *
 * <p>The ends of the dependencies are the buildings of the comparison landscape: the file revision
 * of the second commit, or of the first commit for files removed in the second commit, see {@link
 * LandscapeIdMapBuilder}.
 */
public final class StaticDependencyComparison {

  /**
   * A static dependency between two files of a commit.
   *
   * @param type the type of the dependency
   * @param sourceId the ID of the source file revision
   * @param targetId the ID of the target file revision
   * @param sourcePath the path of the source file
   * @param targetPath the path of the target file
   * @param relationships the relationships between classes or functions of the files that the
   *     dependency consists of, each as a string
   */
  public record FileDependency(
      StaticDependencyType type,
      String sourceId,
      String targetId,
      String sourcePath,
      String targetPath,
      Set<String> relationships) {

    Key key() {
      return new Key(type, sourcePath, targetPath);
    }
  }

  private record Key(StaticDependencyType type, String sourcePath, String targetPath) {}

  private StaticDependencyComparison() {}

  /**
   * The paths of the files whose file revisions of the second commit are needed for {@link
   * #compare}: those at an end of a dependency only of the first commit.
   */
  public static Set<String> pathsOfRemovedDependencies(
      final Collection<FileDependency> first, final Collection<FileDependency> second) {
    final Set<Key> secondKeys = new HashSet<>();
    second.forEach(dependency -> secondKeys.add(dependency.key()));
    final Set<String> paths = new HashSet<>();
    for (final FileDependency dependency : first) {
      if (!secondKeys.contains(dependency.key())) {
        paths.add(dependency.sourcePath());
        paths.add(dependency.targetPath());
      }
    }
    return paths;
  }

  /**
   * Compares the dependencies of the first commit with those of the second.
   *
   * @param first the dependencies of the first commit
   * @param second the dependencies of the second commit
   * @param secondIdsByPath the IDs of the file revisions of the second commit by their path, at
   *     least for the {@link #pathsOfRemovedDependencies paths of the removed dependencies}
   * @return the dependencies of both commits with their comparison, those of the second commit
   *     first
   */
  public static List<StaticDependencyDto> compare(
      final Collection<FileDependency> first,
      final Collection<FileDependency> second,
      final Map<String, String> secondIdsByPath) {
    final Map<Key, FileDependency> firstByKey = byKey(first);
    final Map<Key, FileDependency> secondByKey = byKey(second);

    final List<StaticDependencyDto> compared = new ArrayList<>();
    secondByKey.forEach(
        (key, dependency) -> {
          final FileDependency before = firstByKey.get(key);
          final CommitComparison comparison;
          if (before == null) {
            comparison = CommitComparison.ADDED;
          } else if (before.relationships().equals(dependency.relationships())) {
            comparison = CommitComparison.UNCHANGED;
          } else {
            comparison = CommitComparison.MODIFIED;
          }
          compared.add(
              dto(dependency.type(), dependency.sourceId(), dependency.targetId(), comparison));
        });
    firstByKey.forEach(
        (key, dependency) -> {
          if (!secondByKey.containsKey(key)) {
            compared.add(
                dto(
                    dependency.type(),
                    secondIdsByPath.getOrDefault(dependency.sourcePath(), dependency.sourceId()),
                    secondIdsByPath.getOrDefault(dependency.targetPath(), dependency.targetId()),
                    CommitComparison.REMOVED));
          }
        });
    return compared;
  }

  /** Dependencies by type and paths. Should several have the same, their relationships unite. */
  private static Map<Key, FileDependency> byKey(final Collection<FileDependency> dependencies) {
    final Map<Key, FileDependency> byKey = new LinkedHashMap<>();
    for (final FileDependency dependency : dependencies) {
      byKey.merge(
          dependency.key(),
          dependency,
          (existing, added) -> {
            final Set<String> relationships = new HashSet<>(existing.relationships());
            relationships.addAll(added.relationships());
            return new FileDependency(
                existing.type(),
                existing.sourceId(),
                existing.targetId(),
                existing.sourcePath(),
                existing.targetPath(),
                relationships);
          });
    }
    return byKey;
  }

  private static StaticDependencyDto dto(
      final StaticDependencyType type,
      final String sourceId,
      final String targetId,
      final CommitComparison comparison) {
    return new StaticDependencyDto(
        StaticDependencyDto.idOf(type, sourceId, targetId), type, sourceId, targetId, comparison);
  }
}
