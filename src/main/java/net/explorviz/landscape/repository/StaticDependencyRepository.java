package net.explorviz.landscape.repository;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.explorviz.landscape.api.v3.model.StaticDependencyDto;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;
import org.neo4j.ogm.session.Session;

/**
 * Reads the static dependencies between the files of a commit from the relationships between their
 * classes, or, for method calls, between the functions of their classes, see {@link
 * StaticDependencyWriter}.
 */
@ApplicationScoped
public class StaticDependencyRepository {

  /**
   * Relationships between classes and functions are shared by all commits containing their file
   * revisions, so both of their ends are restricted to the files of the commit. Dependencies within
   * a file connect a building to itself. Of them, only those between classes of the file (extends
   * and implements) and recursive calls are kept.
   */
  private static final String QUERY_TEMPLATE =
      """
      MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(repo:Repository)
        -[:CONTAINS]->(c:Commit {hash: $commitHash})
      WHERE $repositoryName IS NULL OR repo.name = $repositoryName
      MATCH (c)-[:CONTAINS]->(sourceFile:FileRevision)-[:CONTAINS*1..8]->%s
      MATCH %s<-[:CONTAINS]-(targetFile:FileRevision)<-[:CONTAINS]-(c)
      %s
      RETURN DISTINCT id(sourceFile) AS sourceId, id(targetFile) AS targetId
      """;

  /**
   * Path from a class of the source file to the class or function the dependency leads to, {@code
   * target}. The path back from {@code target} to its file is matched separately, as a recursive
   * call leads back along the same relationships, which one pattern does not traverse twice.
   */
  private static String dependencyPattern(final StaticDependencyType type) {
    if (type == StaticDependencyType.CALLS) {
      return "(:Clazz)-[:CONTAINS]->(caller:Function)-[:CALLS]->(target:Function)";
    }
    return "(:Clazz)-[:" + type.name() + "]->(target:Clazz)";
  }

  /**
   * Path from the end of a dependency back towards the file containing it, see above. Dependencies
   * lead to classes or functions of classes, inner classes included.
   */
  private static String targetPattern(final StaticDependencyType type) {
    if (type == StaticDependencyType.CALLS) {
      return "(target)<-[:CONTAINS]-(:Clazz)<-[:CONTAINS*0..7]-(:Clazz)";
    }
    return "(target)<-[:CONTAINS*0..7]-(:Clazz)";
  }

  /** Leaves out the dependencies within a file that are not kept, see above. */
  private static String fileFilter(final StaticDependencyType type) {
    return switch (type) {
      case CALLS -> "WHERE sourceFile <> targetFile OR caller = target";
      case EXTENDS, IMPLEMENTS -> "";
      default -> "WHERE sourceFile <> targetFile";
    };
  }

  /**
   * Fetches the static dependencies of the given type between the files of a commit.
   *
   * @param session the Neo4j session
   * @param landscapeToken the landscape token
   * @param repositoryName the repository of the commit, or {@code null} to consider all
   *     repositories of the landscape
   * @param commitHash the commit hash
   * @param type the dependency type
   * @return the dependencies, at most one per pair of source and target file
   */
  public List<StaticDependencyDto> fetchDependencies(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String commitHash,
      final StaticDependencyType type) {
    final Map<String, Object> params = new HashMap<>();
    params.put("tokenId", landscapeToken);
    params.put("repositoryName", repositoryName);
    params.put("commitHash", commitHash);

    final List<StaticDependencyDto> dependencies = new ArrayList<>();
    session
        .query(
            QUERY_TEMPLATE.formatted(
                dependencyPattern(type), targetPattern(type), fileFilter(type)),
            params)
        .queryResults()
        .forEach(
            row -> {
              final String sourceId = String.valueOf(row.get("sourceId"));
              final String targetId = String.valueOf(row.get("targetId"));
              dependencies.add(
                  new StaticDependencyDto(
                      type.name() + ":" + sourceId + "-" + targetId, type, sourceId, targetId));
            });
    return dependencies;
  }
}
