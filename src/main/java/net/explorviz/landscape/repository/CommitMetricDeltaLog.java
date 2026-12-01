package net.explorviz.landscape.repository;

import io.quarkus.logging.Log;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.explorviz.landscape.api.v3.model.FilteredCommitMetricsDto;
import org.neo4j.ogm.session.Session;

/**
 * The file revisions every accumulated commit of a repository adds to and removes from its first
 * parent, together with the metrics and paths of those revisions. Replaying it sums the metrics of
 * every commit over only the files a filter keeps, see {@link #replay}.
 *
 * <p>The accumulated metrics stored on the commits cover all of their files. Summing a commit's
 * files anew for a filter is as expensive as the accumulation avoids (see {@link
 * CommitMetricsAccumulator}), and would have to be done for every commit. A commit differs from its
 * first parent in only a few file revisions, however, and which ones does not depend on the filter.
 * The log therefore holds these differences, and a filter only decides which of them count. A
 * replay touches every difference once, and the database is not asked at all.
 *
 * <p>The log only covers commits with accumulated metrics, as only their file revisions are known
 * to be complete, and only differences to parents that have accumulated metrics as well. A commit
 * whose parent does not is stored with all of its file revisions. Since the file revisions of an
 * accumulated commit do not change any more, the log is extended by the commits accumulated since
 * the last request instead of being rebuilt, see {@link #update}.
 *
 * <p>The path a filter tests is the one the frontend tests for the building of a file: its path
 * below the root directory of its application. A file below the roots of several applications has
 * one path per application and is kept if any of them is. A file below none falls back to its path
 * in the repository.
 *
 * <p>Not thread-safe; callers synchronize on the log.
 */
final class CommitMetricDeltaLog {

  /** Name of the metric with the number of files of a commit, as stored on commits. */
  private static final String FILE_COUNT_METRIC = "fileCount";

  private static final int REVISION_BATCH_SIZE = FileRevisionRepository.COMMIT_FILE_BATCH_SIZE;

  private static final String FIND_ACCUMULATED_COMMITS =
      """
      MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Repository {name: $repoName})
        -[:CONTAINS]->(c:Commit)
      WHERE c.hasAccumulatedMetrics = true
      OPTIONAL MATCH (c)-[:HAS_FIRST_PARENT]->(p:Commit)
      WHERE p.hasAccumulatedMetrics = true
      RETURN id(c) AS commitId, c.hash AS hash, id(p) AS parentCommitId
      """;

  private static final String FIND_FILE_REVISIONS_OF_COMMIT =
      """
      MATCH (c:Commit) WHERE id(c) = $commitId
      MATCH (c)-[:CONTAINS]->(f:FileRevision)
      RETURN collect(id(f)) AS fileRevIds
      """;

  /**
   * Metric values are read like {@link CommitMetricsAccumulator} sums them: a value that is no
   * number counts towards the number of files with the metric, but adds nothing to its sum.
   */
  private static final String READ_FILE_REVISIONS =
      """
      UNWIND $fileRevIds AS fileRevId
      MATCH (f:FileRevision) WHERE id(f) = fileRevId
      WITH f, properties(f) AS p
      WITH f, p, [k IN keys(p) WHERE k STARTS WITH 'metrics.'] AS metricKeys
      RETURN
        id(f) AS id,
        f.name AS name,
        f.filePath AS filePath,
        coalesce(f.hasFileData, false) AS hasFileData,
        [k IN metricKeys | substring(k, 8)] AS metricNames,
        [k IN metricKeys | coalesce(toFloatOrNull(p[k]), 0.0)] AS metricValues
      """;

  /**
   * The paths below the application roots of the directories holding the repository's file
   * revisions. Applications are found as for the static structure, see {@link StructureRepository},
   * and the directory tree is walked down from their roots for the same reason.
   */
  private static final String READ_DIRECTORY_PATHS =
      """
      CYPHER 25
      MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(repo:Repository {name: $repoName})
      CALL (repo) {
        MATCH (repo)-[:HAS_ROOT]->(:Directory)
          ( ()-[:CONTAINS]->(:Directory) )* (appRoot:Directory)<-[:HAS_ROOT]-(:Application)
        RETURN appRoot
        UNION
        MATCH (:Landscape {tokenId: $tokenId})
          -[:CONTAINS]->(:Application)-[:HAS_ROOT]->(appRoot:Directory)
        WHERE NOT EXISTS { (repo)-[:HAS_ROOT]->(:Directory) }
        RETURN appRoot
      }
      MATCH chain = (appRoot) ( ()-[:CONTAINS]->(:Directory) )* (directory:Directory)
      WITH directory, string.join([node IN nodes(chain)[1..] | node.name], "/") AS prefix
      MATCH (directory)-[:CONTAINS]->(file:FileRevision)
      WHERE coalesce(file.repoName, $repoName) = $repoName
      RETURN prefix, collect(id(file)) AS fileRevIds
      """;

  /**
   * How a commit's file revisions differ from those of its base.
   *
   * @param hash Hash of the commit
   * @param baseCommitId The first parent, or null if the commit is stored with all of its files
   */
  record CommitDelta(String hash, Long baseCommitId, long[] added, long[] removed) {}

  /** A file revision with its metrics as indices into the log's metric names and their values. */
  private record Revision(
      String name, String filePath, boolean hasFileData, int[] metrics, double[] values) {}

  private record AccumulatedCommit(String hash, Long parentCommitId) {}

  private final String landscapeToken;
  private final String repositoryName;

  private final Map<Long, CommitDelta> deltas = new HashMap<>();
  private final Map<Long, Revision> revisions = new HashMap<>();
  private final Map<Long, String[]> directoryPathsByRevision = new HashMap<>();
  private final List<String> metricNames = new ArrayList<>();
  private final Map<String, Integer> metricIndices = new HashMap<>();

  private long version;

  CommitMetricDeltaLog(final String landscapeToken, final String repositoryName) {
    this.landscapeToken = landscapeToken;
    this.repositoryName = repositoryName;
  }

  /** Grows whenever an update changes the log, i.e. whenever replays may yield other totals. */
  long version() {
    return version;
  }

  /**
   * Brings the log in line with the commits that currently have accumulated metrics: adds the
   * differences of commits accumulated since the last update, and drops those of commits that no
   * longer qualify, e.g. because they are gone.
   */
  void update(final Session session) {
    final Map<Long, AccumulatedCommit> commits = readAccumulatedCommits(session);

    final boolean dropped =
        deltas
            .entrySet()
            .removeIf(
                entry ->
                    !commits.containsKey(entry.getKey())
                        || entry.getValue().baseCommitId() != null
                            && !commits.containsKey(entry.getValue().baseCommitId()));

    final Set<Long> newRevisionIds = new HashSet<>();
    int addedCommits = 0;
    for (final Map.Entry<Long, AccumulatedCommit> commit : commits.entrySet()) {
      if (deltas.containsKey(commit.getKey())) {
        continue;
      }
      final CommitDelta delta = readDelta(session, commit.getKey(), commit.getValue());
      deltas.put(commit.getKey(), delta);
      addedCommits++;
      collectUnknown(delta.added(), newRevisionIds);
      collectUnknown(delta.removed(), newRevisionIds);
    }

    if (!newRevisionIds.isEmpty()) {
      readRevisions(session, List.copyOf(newRevisionIds));
      readDirectoryPaths(session);
    }

    if (dropped || addedCommits > 0) {
      version++;
      Log.debugf(
          "Updated metric delta log of repository %s: %d commit(s) added, %d in total, "
              + "%d file revision(s) known",
          repositoryName, addedCommits, deltas.size(), revisions.size());
    }
  }

  /**
   * Sums the metrics of every commit in the log over the file revisions whose path {@code
   * keepsPath} accepts. Commits are visited from their bases on, so each one starts from the totals
   * of its base and only applies its own differences.
   *
   * @return The totals by commit hash
   */
  Map<String, FilteredCommitMetricsDto> replay(final Predicate<String> keepsPath) {
    final int metricCount = metricNames.size();
    final Map<Long, Boolean> keptRevisions = new HashMap<>();
    final Predicate<Long> keepsRevision =
        revisionId -> keptRevisions.computeIfAbsent(revisionId, id -> keeps(id, keepsPath));

    final Map<Long, List<Long>> childrenByBase = new HashMap<>();
    final Deque<Long> pending = new ArrayDeque<>();
    deltas.forEach(
        (commitId, delta) -> {
          if (delta.baseCommitId() == null) {
            pending.add(commitId);
          } else {
            childrenByBase
                .computeIfAbsent(delta.baseCommitId(), id -> new ArrayList<>())
                .add(commitId);
          }
        });

    // Per commit: the sums of the metrics, the numbers of files with them, the number of files.
    final Map<Long, double[]> totalsByCommit = new HashMap<>();
    final Map<String, FilteredCommitMetricsDto> result = new LinkedHashMap<>();
    while (!pending.isEmpty()) {
      final long commitId = pending.poll();
      final CommitDelta delta = deltas.get(commitId);
      final double[] baseTotals =
          delta.baseCommitId() == null ? null : totalsByCommit.get(delta.baseCommitId());
      final double[] totals =
          baseTotals == null ? new double[2 * metricCount + 1] : baseTotals.clone();
      apply(delta.added(), 1, totals, metricCount, keepsRevision);
      apply(delta.removed(), -1, totals, metricCount, keepsRevision);
      result.put(delta.hash(), toTotals(totals, metricCount));

      final List<Long> children = childrenByBase.remove(commitId);
      if (children != null) {
        totalsByCommit.put(commitId, totals);
        pending.addAll(children);
      }
    }
    return result;
  }

  private void apply(
      final long[] revisionIds,
      final int sign,
      final double[] totals,
      final int metricCount,
      final Predicate<Long> keepsRevision) {
    for (final long revisionId : revisionIds) {
      final Revision revision = revisions.get(revisionId);
      if (revision == null || !keepsRevision.test(revisionId)) {
        continue;
      }
      totals[2 * metricCount] += sign;
      if (!revision.hasFileData()) {
        continue;
      }
      for (int i = 0; i < revision.metrics().length; i++) {
        totals[revision.metrics()[i]] += sign * revision.values()[i];
        totals[metricCount + revision.metrics()[i]] += sign;
      }
    }
  }

  private FilteredCommitMetricsDto toTotals(final double[] totals, final int metricCount) {
    final Map<String, Double> metrics = new LinkedHashMap<>();
    final Map<String, Double> fileCounts = new LinkedHashMap<>();
    for (int i = 0; i < metricCount; i++) {
      // Counts are whole numbers, apart from the error of the floating-point sums.
      final double fileCount = Math.rint(totals[metricCount + i]);
      if (fileCount > 0) {
        metrics.put(metricNames.get(i), totals[i]);
        fileCounts.put(metricNames.get(i), fileCount);
      }
    }
    metrics.put(FILE_COUNT_METRIC, Math.rint(totals[2 * metricCount]));
    return new FilteredCommitMetricsDto(metrics, fileCounts);
  }

  private boolean keeps(final long revisionId, final Predicate<String> keepsPath) {
    final Revision revision = revisions.get(revisionId);
    final String[] directoryPaths = directoryPathsByRevision.get(revisionId);
    if (directoryPaths == null) {
      return keepsPath.test(revision.filePath() != null ? revision.filePath() : revision.name());
    }
    for (final String directoryPath : directoryPaths) {
      final String path =
          directoryPath.isEmpty() ? revision.name() : directoryPath + "/" + revision.name();
      if (keepsPath.test(path)) {
        return true;
      }
    }
    return false;
  }

  private void collectUnknown(final long[] revisionIds, final Set<Long> unknown) {
    for (final long revisionId : revisionIds) {
      if (!revisions.containsKey(revisionId)) {
        unknown.add(revisionId);
      }
    }
  }

  private Map<Long, AccumulatedCommit> readAccumulatedCommits(final Session session) {
    final Map<Long, AccumulatedCommit> commits = new HashMap<>();
    session
        .query(FIND_ACCUMULATED_COMMITS, params())
        .queryResults()
        .forEach(
            row ->
                commits.putIfAbsent(
                    ((Number) row.get("commitId")).longValue(),
                    new AccumulatedCommit(
                        (String) row.get("hash"),
                        row.get("parentCommitId") instanceof Number parentId
                            ? parentId.longValue()
                            : null)));
    return commits;
  }

  /**
   * The difference to the parent, unless it is larger than the commit's own files, which happens
   * when the two share few files.
   */
  private CommitDelta readDelta(
      final Session session, final long commitId, final AccumulatedCommit commit) {
    if (commit.parentCommitId() != null) {
      final Map<String, Object> diff =
          singleRow(
              session,
              CommitMetricsAccumulator.DIFF_CONTAINS_SETS,
              Map.of("parentCommitId", commit.parentCommitId(), "childCommitId", commitId));
      if (diff != null) {
        final long[] added = toLongArray(diff.get("addedFileRevIds"));
        final long[] removed = toLongArray(diff.get("removedFileRevIds"));
        if (added.length + removed.length < ((Number) diff.get("childFileCount")).intValue()) {
          return new CommitDelta(commit.hash(), commit.parentCommitId(), added, removed);
        }
      }
    }

    final Map<String, Object> files =
        singleRow(session, FIND_FILE_REVISIONS_OF_COMMIT, Map.of("commitId", commitId));
    return new CommitDelta(
        commit.hash(),
        null,
        files == null ? new long[0] : toLongArray(files.get("fileRevIds")),
        new long[0]);
  }

  private void readRevisions(final Session session, final List<Long> revisionIds) {
    for (int offset = 0; offset < revisionIds.size(); offset += REVISION_BATCH_SIZE) {
      final List<Long> batch =
          revisionIds.subList(offset, Math.min(offset + REVISION_BATCH_SIZE, revisionIds.size()));
      session
          .query(READ_FILE_REVISIONS, Map.of("fileRevIds", batch))
          .queryResults()
          .forEach(this::addRevision);
    }
  }

  private void addRevision(final Map<String, Object> row) {
    final List<String> names = toStringList(row.get("metricNames"));
    final double[] values = toDoubleArray(row.get("metricValues"));
    final int[] indices = new int[names.size()];
    for (int i = 0; i < indices.length; i++) {
      indices[i] =
          metricIndices.computeIfAbsent(
              names.get(i),
              name -> {
                metricNames.add(name);
                return metricNames.size() - 1;
              });
    }
    revisions.put(
        ((Number) row.get("id")).longValue(),
        new Revision(
            (String) row.get("name"),
            (String) row.get("filePath"),
            Boolean.TRUE.equals(row.get("hasFileData")),
            indices,
            values));
  }

  private void readDirectoryPaths(final Session session) {
    final Map<Long, List<String>> paths = new HashMap<>();
    session
        .query(READ_DIRECTORY_PATHS, params())
        .queryResults()
        .forEach(
            row -> {
              final String prefix = (String) row.get("prefix");
              for (final long revisionId : toLongArray(row.get("fileRevIds"))) {
                if (revisions.containsKey(revisionId)) {
                  paths.computeIfAbsent(revisionId, id -> new ArrayList<>(1)).add(prefix);
                }
              }
            });

    // Most files lie below a single application root, so the arrays are shared per directory.
    final Map<List<String>, String[]> shared = new HashMap<>();
    directoryPathsByRevision.clear();
    paths.forEach(
        (revisionId, prefixes) ->
            directoryPathsByRevision.put(
                revisionId,
                shared.computeIfAbsent(
                    prefixes, list -> list.stream().distinct().toArray(String[]::new))));
  }

  private Map<String, Object> params() {
    return Map.of("tokenId", landscapeToken, "repoName", repositoryName);
  }

  private static Map<String, Object> singleRow(
      final Session session, final String query, final Map<String, ?> params) {
    final var rows = session.query(query, params).queryResults().iterator();
    return rows.hasNext() ? rows.next() : null;
  }

  private static long[] toLongArray(final Object value) {
    if (value instanceof long[] array) {
      return array;
    }
    return toNumbers(value).stream().mapToLong(Number::longValue).toArray();
  }

  private static double[] toDoubleArray(final Object value) {
    if (value instanceof double[] array) {
      return array;
    }
    if (value instanceof long[] array) {
      return Arrays.stream(array).asDoubleStream().toArray();
    }
    return toNumbers(value).stream().mapToDouble(Number::doubleValue).toArray();
  }

  private static List<Number> toNumbers(final Object value) {
    final List<Number> numbers = new ArrayList<>();
    if (value instanceof Object[] array) {
      for (final Object element : array) {
        numbers.add((Number) element);
      }
    } else if (value instanceof Collection<?> collection) {
      collection.forEach(element -> numbers.add((Number) element));
    }
    return numbers;
  }

  private static List<String> toStringList(final Object value) {
    final List<String> strings = new ArrayList<>();
    if (value instanceof Object[] array) {
      for (final Object element : array) {
        strings.add(String.valueOf(element));
      }
    } else if (value instanceof Collection<?> collection) {
      collection.forEach(element -> strings.add(String.valueOf(element)));
    }
    return strings;
  }
}
