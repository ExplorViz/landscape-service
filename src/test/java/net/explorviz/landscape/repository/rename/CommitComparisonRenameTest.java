package net.explorviz.landscape.repository.rename;

import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.MetricValue;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.api.v3.model.landscape.DistrictDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.StructureRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

/**
 * Comparing two commits shows renamed and moved districts and buildings once, under their name in
 * the second commit.
 *
 * <p>Between c1 and c2, directory {@code old} was renamed to {@code new} (with its subdirectory),
 * {@code B.java} was moved along and changed, {@code keep/E.java} was renamed to {@code
 * keep/F.java}, and {@code keep/G.java} was moved to {@code new}.
 */
@QuarkusTest
class CommitComparisonRenameTest {

  private static final String TOKEN = "commit-comparison-rename-test";
  private static final String REPO = "repo";

  @Inject SessionFactory sessionFactory;
  @Inject StructureRepository structureRepository;

  private Session session;

  @BeforeEach
  void setUp() {
    session = sessionFactory.openSession();
    resetDatabase(session);
    session.query(
        """
        CREATE (l:Landscape {tokenId: $token})
        CREATE (l)-[:CONTAINS]->(r:Repository {name: 'repo'})
        CREATE (r)-[:HAS_ROOT]->(root:Directory {name: 'repo'})
        CREATE (l)-[:CONTAINS]->(:Application {name: 'repo'})-[:HAS_ROOT]->(root)
        CREATE (root)-[:CONTAINS]->(old:Directory {name: 'old'})
        CREATE (old)-[:CONTAINS]->(oldSub:Directory {name: 'sub'})
        CREATE (root)-[:CONTAINS]->(new:Directory {name: 'new'})
        CREATE (new)-[:CONTAINS]->(newSub:Directory {name: 'sub'})
        CREATE (root)-[:CONTAINS]->(keep:Directory {name: 'keep'})

        CREATE (old)-[:CONTAINS]->(a1:FileRevision {
          name: 'A.java', filePath: 'old/A.java', hash: 'a', repoName: 'repo'})
        CREATE (old)-[:CONTAINS]->(b1:FileRevision {
          name: 'B.java', filePath: 'old/B.java', hash: 'b1', repoName: 'repo',
          `metrics.size`: 5.0})
        CREATE (oldSub)-[:CONTAINS]->(d1:FileRevision {
          name: 'D.java', filePath: 'old/sub/D.java', hash: 'd', repoName: 'repo'})
        CREATE (keep)-[:CONTAINS]->(c:FileRevision {
          name: 'C.java', filePath: 'keep/C.java', hash: 'c', repoName: 'repo'})
        CREATE (keep)-[:CONTAINS]->(e:FileRevision {
          name: 'E.java', filePath: 'keep/E.java', hash: 'e', repoName: 'repo'})
        CREATE (keep)-[:CONTAINS]->(g1:FileRevision {
          name: 'G.java', filePath: 'keep/G.java', hash: 'g', repoName: 'repo'})

        CREATE (new)-[:CONTAINS]->(a2:FileRevision {
          name: 'A.java', filePath: 'new/A.java', hash: 'a', repoName: 'repo'})
        CREATE (new)-[:CONTAINS]->(b2:FileRevision {
          name: 'B.java', filePath: 'new/B.java', hash: 'b2', repoName: 'repo',
          `metrics.size`: 7.0})
        CREATE (newSub)-[:CONTAINS]->(d2:FileRevision {
          name: 'D.java', filePath: 'new/sub/D.java', hash: 'd', repoName: 'repo'})
        CREATE (keep)-[:CONTAINS]->(f:FileRevision {
          name: 'F.java', filePath: 'keep/F.java', hash: 'e', repoName: 'repo'})
        CREATE (new)-[:CONTAINS]->(g2:FileRevision {
          name: 'G.java', filePath: 'new/G.java', hash: 'g', repoName: 'repo'})

        CREATE (r)-[:CONTAINS]->(c1:Commit {hash: 'c1', authorDate: 1000, commitDate: 1000})
        CREATE (r)-[:CONTAINS]->(c2:Commit {hash: 'c2', authorDate: 2000, commitDate: 2000})
        CREATE (c2)-[:HAS_FIRST_PARENT]->(c1)

        CREATE (c1)-[:CONTAINS]->(a1), (c1)-[:CONTAINS]->(b1), (c1)-[:CONTAINS]->(d1)
        CREATE (c1)-[:CONTAINS]->(c), (c1)-[:CONTAINS]->(e), (c1)-[:CONTAINS]->(g1)
        CREATE (c2)-[:CONTAINS]->(a2), (c2)-[:CONTAINS]->(b2), (c2)-[:CONTAINS]->(d2)
        CREATE (c2)-[:CONTAINS]->(c), (c2)-[:CONTAINS]->(f), (c2)-[:CONTAINS]->(g2)

        CREATE (c2)-[:ADDED]->(a2), (c2)-[:ADDED]->(b2), (c2)-[:ADDED]->(d2)
        CREATE (c2)-[:ADDED]->(f), (c2)-[:ADDED]->(g2)
        CREATE (a2)-[:RENAMED_FROM {commitHash: 'c2', similarity: 100}]->(a1)
        CREATE (b2)-[:RENAMED_FROM {commitHash: 'c2', similarity: 70}]->(b1)
        CREATE (d2)-[:RENAMED_FROM {commitHash: 'c2', similarity: 100}]->(d1)
        CREATE (f)-[:RENAMED_FROM {commitHash: 'c2', similarity: 100}]->(e)
        CREATE (g2)-[:RENAMED_FROM {commitHash: 'c2', similarity: 100}]->(g1)
        """,
        Map.of("token", TOKEN));
  }

  @AfterEach
  void tearDown() {
    resetDatabase(session);
  }

  private FlatLandscapeDto compare(final String first, final String second) {
    return structureRepository.fetchCombinedFlatLandscape(
        session, new StructureRepository.CombinedStaticDataRequest(TOKEN, REPO, first, second));
  }

  private static Set<String> buildingFqns(final FlatLandscapeDto landscape) {
    return landscape.buildings().values().stream()
        .map(building -> building.flatBaseModel().fqn())
        .collect(Collectors.toSet());
  }

  private static Set<String> districtFqns(final FlatLandscapeDto landscape) {
    return landscape.districts().values().stream()
        .map(district -> district.flatBaseModel().fqn())
        .collect(Collectors.toSet());
  }

  private static BuildingDto building(final FlatLandscapeDto landscape, final String fqn) {
    return landscape.buildings().values().stream()
        .filter(building -> fqn.equals(building.flatBaseModel().fqn()))
        .findFirst()
        .orElseThrow();
  }

  private static DistrictDto district(final FlatLandscapeDto landscape, final String fqn) {
    return landscape.districts().values().stream()
        .filter(district -> fqn.equals(district.flatBaseModel().fqn()))
        .findFirst()
        .orElseThrow();
  }

  private static CommitComparison comparisonOf(
      final FlatLandscapeDto landscape, final String buildingFqn) {
    return building(landscape, buildingFqn).flatBaseModel().commitComparison();
  }

  @Test
  void renamedNodesAreOnlyShownUnderTheirNewName() {
    final FlatLandscapeDto landscape = compare("c1", "c2");

    assertEquals(
        Set.of(
            "new/A.java",
            "new/B.java",
            "new/sub/D.java",
            "new/G.java",
            "keep/C.java",
            "keep/F.java"),
        buildingFqns(landscape));
    assertEquals(Set.of("new", "new/sub", "keep"), districtFqns(landscape));
  }

  @Test
  void identicalFileIsNotRenamedIfGitDoesNotReportIt() {
    session.query(
        "MATCH (:FileRevision {name: 'F.java'})-[rename:RENAMED_FROM]->() DELETE rename", Map.of());

    final FlatLandscapeDto landscape = compare("c1", "c2");

    assertEquals(CommitComparison.ADDED, comparisonOf(landscape, "keep/F.java"));
    assertEquals(CommitComparison.REMOVED, comparisonOf(landscape, "keep/E.java"));
  }

  @Test
  void identicalFileIsRenamedIfNoRenamesAreKnown() {
    session.query("MATCH ()-[rename:RENAMED_FROM]->() DELETE rename", Map.of());

    assertEquals(CommitComparison.RENAMED, comparisonOf(compare("c1", "c2"), "keep/F.java"));
  }

  @Test
  void renamedDistrictIsMarkedAsRenamed() {
    final FlatLandscapeDto landscape = compare("c1", "c2");

    assertEquals(
        CommitComparison.RENAMED, district(landscape, "new").flatBaseModel().commitComparison());
    // only moved along with its renamed parent
    assertEquals(
        CommitComparison.UNCHANGED,
        district(landscape, "new/sub").flatBaseModel().commitComparison());
  }

  @Test
  void renamedBuildingsAreMarkedByWhatChanged() {
    final FlatLandscapeDto landscape = compare("c1", "c2");

    // moved along with the renamed district
    assertEquals(CommitComparison.UNCHANGED, comparisonOf(landscape, "new/A.java"));
    assertEquals(CommitComparison.UNCHANGED, comparisonOf(landscape, "new/sub/D.java"));
    // moved and changed
    assertEquals(CommitComparison.MODIFIED, comparisonOf(landscape, "new/B.java"));
    // renamed within its district
    assertEquals(CommitComparison.RENAMED, comparisonOf(landscape, "keep/F.java"));
    // moved to another district
    assertEquals(CommitComparison.RENAMED, comparisonOf(landscape, "new/G.java"));
    assertEquals(CommitComparison.UNCHANGED, comparisonOf(landscape, "keep/C.java"));
  }

  @Test
  void movedAndModifiedBuildingComparesMetricsOfBothRevisions() {
    final FlatLandscapeDto landscape = compare("c1", "c2");

    assertEquals(
        new MetricValue("7.0", "5.0"), building(landscape, "new/B.java").metrics().get("size"));
  }

  @Test
  void renamedNodesReferenceOnlyNodesOfTheComparison() {
    final FlatLandscapeDto landscape = compare("c1", "c2");

    final DistrictDto renamed = district(landscape, "new");
    assertEquals(
        Set.of(
            building(landscape, "new/A.java").flatBaseModel().id(),
            building(landscape, "new/B.java").flatBaseModel().id(),
            building(landscape, "new/G.java").flatBaseModel().id()),
        Set.copyOf(renamed.buildingIds()));
    assertEquals(
        Set.of(district(landscape, "new/sub").flatBaseModel().id()),
        Set.copyOf(renamed.districtIds()));
    landscape
        .buildings()
        .values()
        .forEach(
            building ->
                assertTrue(
                    landscape.districts().containsKey(building.parentDistrictId()),
                    () -> building.flatBaseModel().fqn() + " has an unknown parent"));
  }

  @Test
  void childListsOnlyContainNodesOfWhichTheDistrictIsTheParent() {
    final FlatLandscapeDto landscape = compare("c1", "c2");

    // keep/G.java was moved to new: it must not take up space in keep as well
    assertEquals(
        Set.of(
            building(landscape, "keep/C.java").flatBaseModel().id(),
            building(landscape, "keep/F.java").flatBaseModel().id()),
        Set.copyOf(district(landscape, "keep").buildingIds()));
    landscape
        .districts()
        .values()
        .forEach(
            district -> {
              final String id = district.flatBaseModel().id();
              district
                  .buildingIds()
                  .forEach(
                      buildingId ->
                          assertEquals(
                              id,
                              landscape.buildings().get(buildingId).parentDistrictId(),
                              () -> district.flatBaseModel().fqn() + " lists " + buildingId));
              district
                  .districtIds()
                  .forEach(
                      childId ->
                          assertEquals(
                              id,
                              landscape.districts().get(childId).parentDistrictId(),
                              () -> district.flatBaseModel().fqn() + " lists " + childId));
            });
    landscape
        .cities()
        .values()
        .forEach(
            city -> {
              city.buildingIds()
                  .forEach(
                      buildingId ->
                          assertEquals(
                              null, landscape.buildings().get(buildingId).parentDistrictId()));
              city.districtIds()
                  .forEach(
                      districtId ->
                          assertEquals(
                              null, landscape.districts().get(districtId).parentDistrictId()));
            });
  }

  @Test
  void renamesAreAlsoDetectedWhenTheNewerCommitIsSelectedFirst() {
    final FlatLandscapeDto landscape = compare("c2", "c1");

    // the second commit determines the names that are shown
    assertTrue(buildingFqns(landscape).contains("old/B.java"));
    assertEquals(CommitComparison.MODIFIED, comparisonOf(landscape, "old/B.java"));
    assertEquals(
        CommitComparison.RENAMED, district(landscape, "old").flatBaseModel().commitComparison());
  }
}
