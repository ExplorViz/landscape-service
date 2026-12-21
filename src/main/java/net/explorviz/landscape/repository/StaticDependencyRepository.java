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
 * Derives static dependencies between the files of a commit from the structure data persisted by
 * the code analysis.
 *
 * <p>The dependencies are not stored as relationships but resolved at query time: the referenced
 * type names (import names of a file, superclasses, implemented interfaces, outgoing method calls
 * and field types of its classes) are reduced to simple names and matched against the names of the
 * classes declared in the files of the same commit. This keeps the write path of the code analysis
 * untouched and resolves references independently of the order in which files were persisted.
 */
@ApplicationScoped
public class StaticDependencyRepository {

  /** Classes, including inner classes, declared in a file. Functions do not contain classes. */
  private static final String CLASSES_OF_FILE =
      "(sourceFile)-[:CONTAINS*1..8]->(sourceClass:Clazz)";

  private static final String QUERY_TEMPLATE =
      """
      MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(repo:Repository)
        -[:CONTAINS]->(c:Commit {hash: $commitHash})
      WHERE $repositoryName IS NULL OR repo.name = $repositoryName
      MATCH (c)-[:CONTAINS]->(sourceFile:FileRevision)
      %s
      WITH DISTINCT c, sourceFile, rawTarget
      WHERE rawTarget IS NOT NULL AND rawTarget <> ''
      // Split e.g. "java.util.Map<String, ? extends ns::Foo>[]" into the referenced types and
      // reduce each of them to its simple name: "Map", "String" and "Foo".
      UNWIND split(
        replace(replace(replace(replace(replace(rawTarget, '<', ','), '>', ','), '[', ','),
          ']', ','), ' ', ','),
        ',') AS typeName
      WITH c, sourceFile, last(split(last(split(typeName, '::')), '.')) AS targetName
      WITH DISTINCT c, sourceFile, targetName
      WHERE targetName <> '' AND targetName <> '?' AND targetName <> 'extends'
        AND targetName <> 'super'
      MATCH (c)-[:CONTAINS]->(targetFile:FileRevision)-[:CONTAINS]->(:Clazz {name: targetName})
      RETURN DISTINCT id(sourceFile) AS sourceId, id(targetFile) AS targetId
      """;

  private static final Map<StaticDependencyType, String> TARGET_EXTRACTION =
      Map.of(
          StaticDependencyType.IMPORT,
          "UNWIND coalesce(sourceFile.importNames, []) AS rawTarget",
          StaticDependencyType.EXTENDS,
          "MATCH "
              + CLASSES_OF_FILE
              + "\nUNWIND coalesce(sourceClass.superclassFqns, []) AS rawTarget",
          StaticDependencyType.IMPLEMENTS,
          "MATCH "
              + CLASSES_OF_FILE
              + "\nUNWIND coalesce(sourceClass.implementedInterfaces, []) AS rawTarget",
          StaticDependencyType.CALLS,
          "MATCH (sourceFile)-[:CONTAINS*1..9]->(fn:Function)"
              + "\nUNWIND coalesce(fn.outgoingMethodCalls, []) AS rawTarget",
          StaticDependencyType.USES_TYPE,
          "MATCH "
              + CLASSES_OF_FILE
              + "-[:CONTAINS]->(field:Field)"
              + "\nWITH sourceFile, c, field.type AS rawTarget");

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
    final String query = QUERY_TEMPLATE.formatted(TARGET_EXTRACTION.get(type));

    final Map<String, Object> params = new HashMap<>();
    params.put("tokenId", landscapeToken);
    params.put("repositoryName", repositoryName);
    params.put("commitHash", commitHash);

    final List<StaticDependencyDto> dependencies = new ArrayList<>();
    session
        .query(query, params)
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
