package net.explorviz.landscape.repository.rename;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;

/**
 * Knows which file of the second of two compared commits a file of the first commit was renamed to,
 * for example from the renames git detected between the commits.
 */
@FunctionalInterface
public interface BuildingRenameResolver {

  /** Knows of no renames, so that they are only detected by identical file contents. */
  BuildingRenameResolver NONE = (removed, added) -> Optional.empty();

  /**
   * Pairs buildings that were removed with the buildings they were renamed to.
   *
   * @param removed buildings of the first commit whose fqn does not exist in the second commit
   * @param added buildings of the second commit whose fqn does not exist in the first commit
   * @return id of a building of {@code added} by the id of the building of {@code removed} it was
   *     renamed from; empty if it is unknown which files were renamed, as opposed to an empty map
   *     if none were
   */
  Optional<Map<String, String>> resolve(
      Collection<BuildingDto> removed, Collection<BuildingDto> added);
}
