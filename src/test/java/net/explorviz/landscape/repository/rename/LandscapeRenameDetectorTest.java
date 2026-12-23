package net.explorviz.landscape.repository.rename;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.api.v3.model.landscape.CityDto;
import net.explorviz.landscape.api.v3.model.landscape.DistrictDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatBaseModel;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.FlatLandscapeMerger;
import org.junit.jupiter.api.Test;

/** Which districts are paired for given moves of files. Files are matched by their contents. */
class LandscapeRenameDetectorTest {

  /** A landscape of the given files, as contents by path. */
  private static FlatLandscapeDto landscape(final Map<String, String> files) {
    final Map<String, DistrictDto> districts = new HashMap<>();
    final Map<String, BuildingDto> buildings = new HashMap<>();
    files.forEach(
        (path, contents) -> {
          final String parent = LandscapeRenameDetector.parentOf(path);
          buildings.put(
              path, new BuildingDto(model(path), "city", parent, null, Map.of(), contents));
          for (String fqn = parent; fqn != null; fqn = LandscapeRenameDetector.parentOf(fqn)) {
            districts.put(
                fqn,
                new DistrictDto(
                    model(fqn),
                    "city",
                    LandscapeRenameDetector.parentOf(fqn),
                    List.of(),
                    List.of()));
          }
        });
    final CityDto city = new CityDto(model("city"), List.of(), List.of(), List.of(), List.of());
    return new FlatLandscapeDto("token", Map.of("city", city), districts, buildings);
  }

  private static FlatBaseModel model(final String fqn) {
    return new FlatBaseModel(fqn, LandscapeRenameDetector.nameOf(fqn), fqn, null, null, null, null);
  }

  private static Map<String, String> renamedDistricts(
      final Map<String, String> first, final Map<String, String> second) {
    return LandscapeRenameDetector.detect(
            landscape(first), landscape(second), BuildingRenameResolver.NONE)
        .districtFqns();
  }

  @Test
  void pairsNestedDistrictsOfOneMove() {
    assertEquals(
        Map.of("a", "x", "a/sub", "x/sub"),
        renamedDistricts(Map.of("a/1", "1", "a/sub/2", "2"), Map.of("x/1", "1", "x/sub/2", "2")));
  }

  @Test
  void pairsMergedDistrictWithTheOriginOfMostFiles() {
    assertEquals(
        Map.of("a", "x"),
        renamedDistricts(
            Map.of("a/1", "1", "a/2", "2", "b/3", "3"),
            Map.of("x/1", "1", "x/2", "2", "x/3", "3")));
  }

  @Test
  void doesNotPairMergedDistrictWithoutMajority() {
    assertEquals(
        Map.of(), renamedDistricts(Map.of("a/1", "1", "b/2", "2"), Map.of("x/1", "1", "x/2", "2")));
  }

  @Test
  void countsFilesFromDistrictsThatStillExist() {
    // most files of x came from b, which cannot be its partner as it still exists
    assertEquals(
        Map.of(),
        renamedDistricts(
            Map.of("a/1", "1", "b/2", "2", "b/3", "3", "b/4", "4"),
            Map.of("x/1", "1", "x/2", "2", "x/3", "3", "b/4", "4")));
  }

  @Test
  void pairsSplitDistrictWithTheDestinationOfMostFiles() {
    assertEquals(
        Map.of("a", "y"),
        renamedDistricts(
            Map.of("a/1", "1", "a/2", "2", "a/3", "3"),
            Map.of("x/1", "1", "y/2", "2", "y/3", "3")));
  }

  @Test
  void keepsSubdistrictOfRenamedDistrictAlthoughMostOfItsFilesWentElsewhere() {
    assertEquals(
        Map.of("a", "x", "a/sub", "x/sub"),
        renamedDistricts(
            Map.of(
                "a/1", "1", "a/2", "2", "a/3", "3", "a/sub/4", "4", "a/sub/5", "5", "a/sub/6", "6"),
            Map.of(
                "x/1", "1", "x/2", "2", "x/3", "3", "x/sub/4", "4", "y/sub/5", "5", "y/sub/6",
                "6")));
  }

  @Test
  void keepsSubdistrictOfRenamedDistrictWithoutAnyRenamedFile() {
    assertEquals(
        Map.of("a", "x", "a/sub", "x/sub"),
        renamedDistricts(Map.of("a/1", "1", "a/sub/2", "2"), Map.of("x/1", "1", "x/sub/3", "3")));
  }

  /** Comparison of every node of the merged landscape by its fqn. */
  private static Map<String, CommitComparison> comparisons(
      final Map<String, String> first, final Map<String, String> second) {
    final FlatLandscapeDto from = landscape(first);
    final FlatLandscapeDto to = landscape(second);
    final FlatLandscapeDto merged =
        new FlatLandscapeMerger()
            .merge(
                "token",
                from,
                to,
                LandscapeRenameDetector.detect(from, to, BuildingRenameResolver.NONE));
    final Map<String, CommitComparison> result = new HashMap<>();
    merged
        .districts()
        .values()
        .forEach(d -> result.put(d.flatBaseModel().fqn(), d.flatBaseModel().commitComparison()));
    merged
        .buildings()
        .values()
        .forEach(b -> result.put(b.flatBaseModel().fqn(), b.flatBaseModel().commitComparison()));
    return result;
  }

  @Test
  void allPartsOfSplitDistrictAreRenamed() {
    assertEquals(
        Map.of(
            "x", CommitComparison.RENAMED,
            "x/src", CommitComparison.UNCHANGED,
            "x/src/1", CommitComparison.UNCHANGED,
            "x/src/2", CommitComparison.UNCHANGED,
            "y", CommitComparison.RENAMED,
            "y/src", CommitComparison.UNCHANGED,
            "y/src/3", CommitComparison.UNCHANGED),
        comparisons(
            Map.of("a/src/1", "1", "a/src/2", "2", "a/src/3", "3"),
            Map.of("x/src/1", "1", "x/src/2", "2", "y/src/3", "3")));
  }

  @Test
  void partOfRemainingDistrictIsRenamedIfItKeptItsName() {
    assertEquals(
        Map.of(
            "a", CommitComparison.UNCHANGED,
            "a/test", CommitComparison.UNCHANGED,
            "a/test/1", CommitComparison.UNCHANGED,
            "b", CommitComparison.ADDED,
            "b/test", CommitComparison.RENAMED,
            "b/test/2", CommitComparison.UNCHANGED),
        comparisons(
            Map.of("a/test/1", "1", "a/test/2", "2"), Map.of("a/test/1", "1", "b/test/2", "2")));
  }

  @Test
  void newDistrictWithFilesOfRemainingDistrictIsAdded() {
    assertEquals(
        Map.of(
            "a", CommitComparison.UNCHANGED,
            "a/1", CommitComparison.UNCHANGED,
            "b", CommitComparison.ADDED,
            "b/2", CommitComparison.RENAMED),
        comparisons(Map.of("a/1", "1", "a/2", "2"), Map.of("a/1", "1", "b/2", "2")));
  }

  @Test
  void districtsOfTheSameNameArePairedIfTheMoveChangedTheDepth() {
    assertEquals(
        Map.of(
            "core", "spring",
            "core/test", "spring/test",
            "core/test/kieker", "spring/test/kieker",
            "core/test/kieker/junit/probe", "spring/test/kieker/probe"),
        renamedDistricts(
            Map.of("core/test/kieker/junit/probe/1", "1"),
            Map.of("spring/test/kieker/probe/1", "1")));
  }

  @Test
  void districtThatGotMostFilesOfRemainingDistrictIsRenamed() {
    final Map<String, CommitComparison> comparisons =
        comparisons(
            Map.of("a/1", "1", "a/2", "2", "a/3", "3"), Map.of("a/1", "1", "x/2", "2", "x/3", "3"));

    assertEquals(CommitComparison.UNCHANGED, comparisons.get("a"));
    assertEquals(CommitComparison.RENAMED, comparisons.get("x"));
    assertEquals(CommitComparison.UNCHANGED, comparisons.get("x/2"));
  }

  @Test
  void partWithMostlyNewFilesIsAdded() {
    final Map<String, CommitComparison> comparisons =
        comparisons(
            Map.of("a/1", "1", "a/2", "2", "a/3", "3"),
            Map.of("x/1", "1", "x/2", "2", "y/3", "3", "y/4", "4", "y/5", "5"));

    assertEquals(CommitComparison.RENAMED, comparisons.get("x"));
    assertEquals(CommitComparison.ADDED, comparisons.get("y"));
    assertEquals(CommitComparison.RENAMED, comparisons.get("y/3"));
  }

  @Test
  void onlyComparesContentsIfRenamesAreUnknown() {
    final FlatLandscapeDto first = landscape(Map.of("a/.gitignore", "1"));
    final FlatLandscapeDto second = landscape(Map.of("x/.gitignore", "1"));

    assertEquals(
        Map.of("a/.gitignore", "x/.gitignore"),
        LandscapeRenameDetector.detect(first, second, BuildingRenameResolver.NONE).buildingFqns());
    assertEquals(
        LandscapeRenames.NONE,
        LandscapeRenameDetector.detect(first, second, (removed, added) -> Optional.of(Map.of())));
  }

  @Test
  void districtMovedIntoRenamedDistrictFromElsewhereIsRenamed() {
    final Map<String, CommitComparison> comparisons =
        comparisons(
            Map.of("a/1", "1", "a/2", "2", "a/3", "3", "b/src/sub/4", "4", "b/5", "5"),
            Map.of("x/1", "1", "x/2", "2", "x/3", "3", "x/src/sub/4", "4", "b/5", "5"));

    assertEquals(CommitComparison.RENAMED, comparisons.get("x"));
    assertEquals(CommitComparison.RENAMED, comparisons.get("x/src"));
    assertEquals(CommitComparison.UNCHANGED, comparisons.get("x/src/sub"));
    assertEquals(CommitComparison.UNCHANGED, comparisons.get("x/src/sub/4"));
  }

  @Test
  void parentsOfMovedDistrictWithTheSamePathAreNotAdded() {
    final Map<String, CommitComparison> comparisons =
        comparisons(
            Map.of("a/src/lib/sub/1", "1", "a/src/2", "2"),
            Map.of("a/src/2", "2", "y/src/lib/sub/1", "1", "y/src/3", "3", "y/src/4", "4"));

    assertEquals(CommitComparison.ADDED, comparisons.get("y"));
    assertEquals(CommitComparison.RENAMED, comparisons.get("y/src"));
    assertEquals(CommitComparison.UNCHANGED, comparisons.get("y/src/lib"));
    assertEquals(CommitComparison.UNCHANGED, comparisons.get("y/src/lib/sub"));
  }

  @Test
  void districtWhoseBuildingsAllMovedElsewhereIsNotShown() {
    assertEquals(
        Set.of("b", "b/1", "b/2", "b/3", "c", "c/4", "c/5", "c/6"),
        comparisons(
                Map.of("a/1", "1", "a/4", "4", "b/2", "2", "b/3", "3", "c/5", "5", "c/6", "6"),
                Map.of("b/1", "1", "b/2", "2", "b/3", "3", "c/4", "4", "c/5", "5", "c/6", "6"))
            .keySet());
  }
}
