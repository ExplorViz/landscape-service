package net.explorviz.landscape.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.StaticDependencyDto;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;
import net.explorviz.landscape.repository.StaticDependencyComparison.FileDependency;
import org.junit.jupiter.api.Test;

class StaticDependencyComparisonTest {

  private static FileDependency calls(
      final String sourceId,
      final String targetId,
      final String sourcePath,
      final String targetPath,
      final String... relationships) {
    return new FileDependency(
        StaticDependencyType.CALLS,
        sourceId,
        targetId,
        sourcePath,
        targetPath,
        Set.of(relationships));
  }

  @Test
  void dependenciesAreComparedByTypeAndPathsOfTheirFiles() {
    // Service.java was modified: its file revision is 11 in the first commit and 21 in the second.
    final List<FileDependency> first =
        List.of(
            calls("11", "12", "Service.java", "Repository.java", "Service#save->Repository#save"),
            calls("11", "13", "Service.java", "Model.java", "Service#load->Model#Model"),
            calls("11", "14", "Service.java", "Util.java", "Service#save->Util#log"));
    final List<FileDependency> second =
        List.of(
            // Service.java calls one more method of Repository.java.
            calls(
                "21",
                "12",
                "Service.java",
                "Repository.java",
                "Service#save->Repository#save",
                "Service#delete->Repository#delete"),
            calls("21", "13", "Service.java", "Model.java", "Service#load->Model#Model"),
            calls(
                "21", "25", "Service.java", "Controller.java", "Service#save->Controller#notify"));

    assertEquals(
        Set.of("Service.java", "Util.java"),
        StaticDependencyComparison.pathsOfRemovedDependencies(first, second));

    assertEquals(
        List.of(
            dependency("21", "12", CommitComparison.MODIFIED),
            dependency("21", "13", CommitComparison.UNCHANGED),
            dependency("21", "25", CommitComparison.ADDED),
            // Util.java is no longer in the second commit, so its building is the one of the first.
            dependency("21", "14", CommitComparison.REMOVED)),
        StaticDependencyComparison.compare(first, second, Map.of("Service.java", "21")));
  }

  @Test
  void dependenciesOfDifferentTypesBetweenTheSameFilesAreComparedSeparately() {
    final FileDependency imports =
        new FileDependency(
            StaticDependencyType.IMPORT, "1", "2", "A.java", "B.java", Set.of("A->B"));

    assertEquals(
        List.of(
            dependency("1", "2", CommitComparison.ADDED),
            new StaticDependencyDto(
                "IMPORT:1-2", StaticDependencyType.IMPORT, "1", "2", CommitComparison.REMOVED)),
        StaticDependencyComparison.compare(
            List.of(imports), List.of(calls("1", "2", "A.java", "B.java", "A#a->B#b")), Map.of()));
  }

  private static StaticDependencyDto dependency(
      final String sourceId, final String targetId, final CommitComparison comparison) {
    return new StaticDependencyDto(
        "CALLS:" + sourceId + "-" + targetId,
        StaticDependencyType.CALLS,
        sourceId,
        targetId,
        comparison);
  }
}
