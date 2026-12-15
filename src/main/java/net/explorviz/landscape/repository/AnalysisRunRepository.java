package net.explorviz.landscape.repository;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import net.explorviz.landscape.ogm.AnalysisRun;
import org.neo4j.ogm.session.Session;

/** Reads the analysis runs of repositories. */
@ApplicationScoped
public class AnalysisRunRepository {

  /**
   * Returns the analysis runs of a repository, the latest first.
   *
   * @param session the session to query with
   * @param tokenId token of the landscape that contains the repository
   * @param repositoryName name of the repository
   * @return the analysis runs, or an empty list if there are none or the repository is unknown
   */
  public List<AnalysisRun> findAnalysisRuns(
      final Session session, final String tokenId, final String repositoryName) {
    final List<AnalysisRun> analysisRuns = new ArrayList<>();
    session
        .query(
            AnalysisRun.class,
            """
            MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Repository {name: $name})
                  -[:HAS_ANALYSIS_RUN]->(a:AnalysisRun)
            RETURN a;
            """,
            Map.of("tokenId", tokenId, "name", repositoryName))
        .forEach(analysisRuns::add);
    analysisRuns.sort(
        Comparator.comparing(
            AnalysisRun::getStartTime, Comparator.nullsLast(Comparator.reverseOrder())));
    return analysisRuns;
  }
}
