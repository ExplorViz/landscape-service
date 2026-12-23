package net.explorviz.landscape.api.v3.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/**
 * A static code dependency between two files (buildings) of a commit, e.g. an import or an
 * inheritance relationship between classes declared in these files.
 *
 * @param id Unique identifier of the dependency, derived from type, source and target
 * @param type Type of the dependency, see {@link StaticDependencyType}
 * @param sourceBuildingId ID of the building (file revision) the dependency originates from
 * @param targetBuildingId ID of the building (file revision) the dependency points to
 * @param commitComparison When two commits are compared, whether the dependency was added in the
 *     second commit, removed from the first, changed or left unchanged; absent for one commit
 */
@JsonInclude(Include.NON_NULL)
public record StaticDependencyDto(
    String id,
    StaticDependencyType type,
    String sourceBuildingId,
    String targetBuildingId,
    CommitComparison commitComparison) {

  /** A dependency of a single commit. */
  public StaticDependencyDto(
      final String id,
      final StaticDependencyType type,
      final String sourceBuildingId,
      final String targetBuildingId) {
    this(id, type, sourceBuildingId, targetBuildingId, null);
  }

  /** The identifier of the dependency of the given type between the given buildings. */
  public static String idOf(
      final StaticDependencyType type,
      final String sourceBuildingId,
      final String targetBuildingId) {
    return type.name() + ":" + sourceBuildingId + "-" + targetBuildingId;
  }
}
