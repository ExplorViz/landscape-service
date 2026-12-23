package net.explorviz.landscape.repository;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.StaticDependencyDto;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;
import net.explorviz.landscape.repository.StaticDependencyComparison.FileDependency;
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
      %s
      """;

  private static final String RETURN_FILES =
      "RETURN DISTINCT id(sourceFile) AS sourceId, id(targetFile) AS targetId";

  /** The path of a file revision. Files without one, e.g. of example data, are told by name. */
  private static String pathOf(final String fileRevision) {
    return "coalesce(%1$s.filePath, %1$s.name)".formatted(fileRevision);
  }

  /** Also the paths of the files and the relationships that each dependency consists of. */
  private static String returnFilesWithRelationships(final StaticDependencyType type) {
    final String relationship =
        type == StaticDependencyType.CALLS
            ? "sourceClass.name + '#' + caller.name + '->' + targetClass.name + '#' + target.name"
            : "sourceClass.name + '->' + target.name";
    final String returnClause =
        """
        RETURN id(sourceFile) AS sourceId, id(targetFile) AS targetId,
          %s AS sourcePath, %s AS targetPath, collect(DISTINCT %s) AS relationships
        """;
    return returnClause.formatted(pathOf("sourceFile"), pathOf("targetFile"), relationship);
  }

  private static final String FILES_BY_PATH_QUERY =
      """
      MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(repo:Repository)
        -[:CONTAINS]->(c:Commit {hash: $commitHash})
      WHERE $repositoryName IS NULL OR repo.name = $repositoryName
      MATCH (c)-[:CONTAINS]->(file:FileRevision)
      WITH file, %s AS path
      WHERE path IN $paths
      RETURN path, id(file) AS id
      """
          .formatted(pathOf("file"));

  /**
   * Path from a class of the source file to the class or function the dependency leads to, {@code
   * target}. The path back from {@code target} to its file is matched separately, as a recursive
   * call leads back along the same relationships, which one pattern does not traverse twice.
   */
  private static String dependencyPattern(final StaticDependencyType type) {
    if (type == StaticDependencyType.CALLS) {
      return "(sourceClass:Clazz)-[:CONTAINS]->(caller:Function)-[:CALLS]->(target:Function)";
    }
    return "(sourceClass:Clazz)-[:" + type.name() + "]->(target:Clazz)";
  }

  /**
   * Path from the end of a dependency back towards the file containing it, see above. Dependencies
   * lead to classes or functions of classes, inner classes included.
   */
  private static String targetPattern(final StaticDependencyType type) {
    if (type == StaticDependencyType.CALLS) {
      return "(target)<-[:CONTAINS]-(targetClass:Clazz)<-[:CONTAINS*0..7]-(:Clazz)";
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
    final List<StaticDependencyDto> dependencies = new ArrayList<>();
    session
        .query(query(type, RETURN_FILES), params(landscapeToken, repositoryName, commitHash))
        .queryResults()
        .forEach(
            row -> {
              final String sourceId = String.valueOf(row.get("sourceId"));
              final String targetId = String.valueOf(row.get("targetId"));
              dependencies.add(
                  new StaticDependencyDto(
                      StaticDependencyDto.idOf(type, sourceId, targetId),
                      type,
                      sourceId,
                      targetId));
            });
    return dependencies;
  }

  /**
   * Fetches the static dependencies of the given type of two commits and compares them, see {@link
   * StaticDependencyComparison}.
   *
   * @param session the Neo4j session
   * @param landscapeToken the landscape token
   * @param repositoryName the repository of the commits, or {@code null} to consider all
   *     repositories of the landscape
   * @param firstCommitHash the hash of the earlier commit
   * @param secondCommitHash the hash of the later commit
   * @param type the dependency type
   * @return the dependencies of both commits, with their ends in the comparison landscape
   */
  public List<StaticDependencyDto> compareDependencies(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String firstCommitHash,
      final String secondCommitHash,
      final StaticDependencyType type) {
    final List<FileDependency> first =
        fetchFileDependencies(session, landscapeToken, repositoryName, firstCommitHash, type);
    final List<FileDependency> second =
        fetchFileDependencies(session, landscapeToken, repositoryName, secondCommitHash, type);
    final Set<String> paths = StaticDependencyComparison.pathsOfRemovedDependencies(first, second);
    final Map<String, String> secondIdsByPath =
        paths.isEmpty()
            ? Map.of()
            : fetchFileIdsByPath(session, landscapeToken, repositoryName, secondCommitHash, paths);
    return StaticDependencyComparison.compare(first, second, secondIdsByPath);
  }

  private List<FileDependency> fetchFileDependencies(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String commitHash,
      final StaticDependencyType type) {
    final List<FileDependency> dependencies = new ArrayList<>();
    session
        .query(
            query(type, returnFilesWithRelationships(type)),
            params(landscapeToken, repositoryName, commitHash))
        .queryResults()
        .forEach(
            row ->
                dependencies.add(
                    new FileDependency(
                        type,
                        String.valueOf(row.get("sourceId")),
                        String.valueOf(row.get("targetId")),
                        (String) row.get("sourcePath"),
                        (String) row.get("targetPath"),
                        toStrings(row.get("relationships")))));
    return dependencies;
  }

  private Map<String, String> fetchFileIdsByPath(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String commitHash,
      final Set<String> paths) {
    final Map<String, Object> params = params(landscapeToken, repositoryName, commitHash);
    params.put("paths", List.copyOf(paths));
    final Map<String, String> idsByPath = new HashMap<>();
    session
        .query(FILES_BY_PATH_QUERY, params)
        .queryResults()
        .forEach(
            row -> idsByPath.putIfAbsent((String) row.get("path"), String.valueOf(row.get("id"))));
    return idsByPath;
  }

  private static Set<String> toStrings(final Object values) {
    final Set<String> strings = new HashSet<>();
    if (values instanceof Object[] array) {
      for (final Object value : array) {
        strings.add(String.valueOf(value));
      }
    } else if (values instanceof Iterable<?> iterable) {
      iterable.forEach(value -> strings.add(String.valueOf(value)));
    }
    return strings;
  }

  private static String query(final StaticDependencyType type, final String returnClause) {
    return QUERY_TEMPLATE.formatted(
        dependencyPattern(type), targetPattern(type), fileFilter(type), returnClause);
  }

  private static Map<String, Object> params(
      final String landscapeToken, final String repositoryName, final String commitHash) {
    final Map<String, Object> params = new HashMap<>();
    params.put("tokenId", landscapeToken);
    params.put("repositoryName", repositoryName);
    params.put("commitHash", commitHash);
    return params;
  }
}
