package net.explorviz.landscape.repository;

import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;
import org.neo4j.ogm.session.Session;

/**
 * Stores the static dependencies of a commit as relationships, one relationship type per {@link
 * StaticDependencyType}: method calls between {@code Function} nodes, all others between {@code
 * Clazz} nodes.
 *
 * <p>The dependencies are derived from the analysis data of the classes: the import names of their
 * file, their superclasses and implemented interfaces and the types of their fields. Each
 * referenced type is reduced to its simple name and resolved to the classes of that name, inner
 * classes included, in the files of the same commit. Method calls are taken from the outgoing
 * method calls of the functions of the classes, in the form {@code Class#method/argumentCount} (see
 * the code analyzer), and resolved to the functions of that name in the classes of that name, inner
 * classes included. Of overloaded functions, those whose number of parameters matches the number of
 * arguments are taken, or all of them if none matches (e.g. for varargs) or the number is unknown
 * (e.g. for method references). A called method that a class lacks, e.g. an inherited one, is added
 * to the class as a function with the property {@code unknown}, so that the call is not lost.
 * Resolution waits until all files of a commit are persisted, so references do not depend on the
 * order in which files arrive.
 *
 * <p>{@code Clazz} and {@code Function} nodes are shared by all commits that contain their file
 * revision, and so are their relationships. Readers therefore restrict both ends of a relationship
 * to the files of the commit they look at. A commit whose first parent already has its dependencies
 * only resolves the references from and to the file revisions it added or modified; the others are
 * in place.
 */
@ApplicationScoped
public class StaticDependencyWriter {

  /** Property on {@code Commit} nodes whose static dependencies are stored. */
  public static final String RESOLVED_PROPERTY = "hasStaticDependencies";

  private static final String ANALYZED_WITH_DEPENDENCIES =
      """
      MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Repository {name: $repoName})
        -[:HAS_ANALYSIS_RUN]->(run:AnalysisRun)
      RETURN coalesce(run.analyzeJavaDependencies, false) AS enabled
      ORDER BY run.startTime DESC
      LIMIT 1
      """;

  private static final String CHANGED_FILE_REVISIONS =
      """
      MATCH (c:Commit) WHERE id(c) = $commitId
      OPTIONAL MATCH (c)-[:HAS_FIRST_PARENT]->(parent:Commit)
      WITH c, coalesce(parent.hasStaticDependencies, false) AS parentResolved
      OPTIONAL MATCH (c)-[:ADDED|MODIFIED]->(f:FileRevision)
      WHERE (c)-[:CONTAINS]->(f)
      RETURN parentResolved, collect(DISTINCT id(f)) AS changedFileIds
      """;

  private static final String MARK_RESOLVED =
      "MATCH (c:Commit) WHERE id(c) = $commitId SET c." + RESOLVED_PROPERTY + " = true";

  /** Classes, including inner classes, declared in a file. Functions do not contain classes. */
  private static final String CLASSES_OF_FILE = "(sourceFile)-[:CONTAINS*1..8]->(source:Clazz)";

  private static final String RESOLVE_TEMPLATE =
      """
      MATCH (c:Commit) WHERE id(c) = $commitId
      MATCH (c)-[:CONTAINS]->(sourceFile:FileRevision)
      WHERE $sourceFileIds IS NULL OR id(sourceFile) IN $sourceFileIds
      %s
      WITH DISTINCT c, source, rawTarget
      WHERE rawTarget IS NOT NULL AND rawTarget <> ''
      // Split e.g. "java.util.Map<String, ? extends ns::Foo>[]" into the referenced types and
      // reduce each of them to its simple name: "Map", "String" and "Foo".
      UNWIND split(
        replace(replace(replace(replace(replace(rawTarget, '<', ','), '>', ','), '[', ','),
          ']', ','), ' ', ','),
        ',') AS typeName
      WITH c, source, last(split(last(split(typeName, '::')), '.')) AS targetName
      WITH DISTINCT c, source, targetName
      WHERE NOT targetName IN ['', '?', 'extends', 'super']
      // Inner classes included
      MATCH (target:Clazz {name: targetName})<-[:CONTAINS*1..8]-(targetFile:FileRevision)
        <-[:CONTAINS]-(c)
      WHERE target <> source AND ($targetFileIds IS NULL OR id(targetFile) IN $targetFileIds)
      MERGE (source)-[:%s]->(target)
      RETURN count(*) AS dependencies
      """;

  /**
   * Resolves outgoing method calls of the form {@code Class#method/argumentCount} to functions. A
   * method that a class of the commit lacks (e.g. an inherited one) is added to the class as a
   * function marked as unknown, so the call is kept. A recursive call is a relationship of the
   * function to itself.
   */
  private static final String RESOLVE_CALLS =
      """
      MATCH (c:Commit) WHERE id(c) = $commitId
      MATCH (c)-[:CONTAINS]->(sourceFile:FileRevision)
      WHERE $sourceFileIds IS NULL OR id(sourceFile) IN $sourceFileIds
      MATCH (sourceFile)-[:CONTAINS*1..8]->(:Clazz)-[:CONTAINS]->(source:Function)
      WHERE NOT coalesce(source.unknown, false)
      UNWIND coalesce(source.outgoingMethodCalls, []) AS call
      WITH c, source, split(call, '#') AS classAndMethod
      WHERE size(classAndMethod) = 2
      WITH c, source, classAndMethod[0] AS className, split(classAndMethod[1], '/') AS method
      WITH DISTINCT c, source, className, method[0] AS methodName,
        CASE WHEN size(method) = 2 THEN toInteger(method[1]) END AS argumentCount
      MATCH (c)-[:CONTAINS]->(targetFile:FileRevision)-[:CONTAINS*1..8]->(targetClass:Clazz)
      WHERE targetClass.name = className
        AND ($targetFileIds IS NULL OR id(targetFile) IN $targetFileIds)
      OPTIONAL MATCH (targetClass)-[:CONTAINS]->(candidate:Function {name: methodName})
      WHERE NOT coalesce(candidate.unknown, false)
      WITH source, targetClass, methodName, argumentCount, collect(DISTINCT candidate) AS candidates
      WITH source, targetClass, methodName, candidates,
        [candidate IN candidates WHERE argumentCount IS NOT NULL
          AND size([(candidate)-[:CONTAINS]->(p:Parameter) | p]) = argumentCount] AS matching
      UNWIND CASE
        WHEN size(matching) > 0 THEN matching
        WHEN size(candidates) > 0 THEN candidates
        ELSE [null]
      END AS known
      CALL (targetClass, methodName, known) {
        WITH targetClass, known WHERE known IS NULL
        MERGE (targetClass)-[:CONTAINS]->(unknown:Function {name: methodName, unknown: true})
        RETURN unknown AS target
        UNION
        WITH known WHERE known IS NOT NULL
        RETURN known AS target
      }
      WITH DISTINCT source, target
      MERGE (source)-[:CALLS]->(target)
      RETURN count(*) AS dependencies
      """;

  private static final Map<StaticDependencyType, String> SOURCE_EXTRACTION =
      Map.of(
          // Imports belong to a file; they are dependencies of its top-level classes.
          StaticDependencyType.IMPORT,
          "MATCH (sourceFile)-[:CONTAINS]->(source:Clazz)"
              + "\nUNWIND coalesce(sourceFile.importNames, []) AS rawTarget",
          StaticDependencyType.EXTENDS,
          "MATCH " + CLASSES_OF_FILE + "\nUNWIND coalesce(source.superclassFqns, []) AS rawTarget",
          StaticDependencyType.IMPLEMENTS,
          "MATCH "
              + CLASSES_OF_FILE
              + "\nUNWIND coalesce(source.implementedInterfaces, []) AS rawTarget",
          StaticDependencyType.USES_TYPE,
          "MATCH "
              + CLASSES_OF_FILE
              + "-[:CONTAINS]->(field:Field)"
              + "\nWITH c, source, field.type AS rawTarget");

  /**
   * Stores the static dependencies of the given fully persisted commits if the latest analysis run
   * of the repository analyzed them.
   */
  public void writeForCommits(
      final Session session,
      final String landscapeToken,
      final String repoName,
      final Collection<Long> commitIds) {
    if (commitIds.isEmpty() || !isEnabled(session, landscapeToken, repoName)) {
      return;
    }
    for (final Long commitId : commitIds) {
      writeForCommit(session, commitId);
    }
  }

  /** Stores the static dependencies of a fully persisted commit. */
  public void writeForCommit(final Session session, final long commitId) {
    final long start = System.nanoTime();
    final Map<String, Object> changed =
        session
            .query(CHANGED_FILE_REVISIONS, Map.of("commitId", commitId))
            .queryResults()
            .iterator()
            .next();
    final boolean parentResolved = Boolean.TRUE.equals(changed.get("parentResolved"));

    final List<Long> changedFileIds = toLongList(changed.get("changedFileIds"));

    long dependencies = 0;
    for (final StaticDependencyType type : StaticDependencyType.values()) {
      if (!parentResolved) {
        dependencies += resolve(session, commitId, type, null, null);
      } else if (!changedFileIds.isEmpty()) {
        // References from the changed files, and references from all files to the changed ones.
        dependencies += resolve(session, commitId, type, changedFileIds, null);
        dependencies += resolve(session, commitId, type, null, changedFileIds);
      }
    }
    session.query(MARK_RESOLVED, Map.of("commitId", commitId));

    Log.debugf(
        "Resolved %d static dependencies of commit %d (%s) in %d ms",
        dependencies,
        commitId,
        parentResolved ? changedFileIds.size() + " changed files" : "all files",
        (System.nanoTime() - start) / 1_000_000L);
  }

  /** OGM returns lists of ids as arrays, or as collections depending on the driver mapping. */
  private static List<Long> toLongList(final Object value) {
    final List<Long> ids = new ArrayList<>();
    if (value instanceof long[] array) {
      for (final long id : array) {
        ids.add(id);
      }
    } else if (value instanceof Object[] array) {
      for (final Object id : array) {
        ids.add(((Number) id).longValue());
      }
    } else if (value instanceof Collection<?> collection) {
      collection.forEach(id -> ids.add(((Number) id).longValue()));
    }
    return ids;
  }

  private boolean isEnabled(
      final Session session, final String landscapeToken, final String repoName) {
    final var rows =
        session
            .query(
                ANALYZED_WITH_DEPENDENCIES, Map.of("tokenId", landscapeToken, "repoName", repoName))
            .queryResults()
            .iterator();
    return rows.hasNext() && Boolean.TRUE.equals(rows.next().get("enabled"));
  }

  private long resolve(
      final Session session,
      final long commitId,
      final StaticDependencyType type,
      final List<Long> sourceFileIds,
      final List<Long> targetFileIds) {
    final Map<String, Object> params = new HashMap<>();
    params.put("commitId", commitId);
    params.put("sourceFileIds", sourceFileIds);
    params.put("targetFileIds", targetFileIds);
    final String query =
        type == StaticDependencyType.CALLS
            ? RESOLVE_CALLS
            : RESOLVE_TEMPLATE.formatted(SOURCE_EXTRACTION.get(type), type.name());
    final var rows = session.query(query, params).queryResults().iterator();
    return rows.hasNext() ? ((Number) rows.next().get("dependencies")).longValue() : 0;
  }
}
