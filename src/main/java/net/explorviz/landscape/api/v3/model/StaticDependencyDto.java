package net.explorviz.landscape.api.v3.model;

/**
 * A static code dependency between two files (buildings) of a commit, e.g. an import or an
 * inheritance relationship between classes declared in these files.
 *
 * @param id Unique identifier of the dependency, derived from type, source and target
 * @param type Type of the dependency, see {@link StaticDependencyType}
 * @param sourceBuildingId ID of the building (file revision) the dependency originates from
 * @param targetBuildingId ID of the building (file revision) the dependency points to
 */
public record StaticDependencyDto(
    String id, StaticDependencyType type, String sourceBuildingId, String targetBuildingId) {}
