package net.explorviz.landscape.repository;

import java.util.Map;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.rename.LandscapeRenames;

/** Merges two flat landscapes from different commits into one comparison landscape. */
public final class FlatLandscapeMerger {

  public FlatLandscapeDto merge(
      final String token, final FlatLandscapeDto first, final FlatLandscapeDto second) {
    return merge(token, first, second, LandscapeRenames.NONE);
  }

  /** Merges both landscapes and shows every renamed node only once, under its new name. */
  public FlatLandscapeDto merge(
      final String token,
      final FlatLandscapeDto first,
      final FlatLandscapeDto second,
      final LandscapeRenames renames) {

    final Map<String, String> idMap = LandscapeIdMapBuilder.build(first, second, renames);

    return LandscapeCommitDiffMerger.merge(token, first, second, idMap, renames);
  }
}
