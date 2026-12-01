package net.explorviz.landscape.repository;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.explorviz.landscape.api.v3.model.FilteredCommitMetricsDto;
import net.explorviz.landscape.util.FilePathFilter;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.neo4j.ogm.session.Session;

/**
 * Accumulated commit metrics over only the files that the inclusion and exclusion expressions of
 * the frontend's entity filter keep, computed on request.
 *
 * <p>Each repository's {@link CommitMetricDeltaLog} is kept between requests and extended by the
 * commits accumulated since, so that a request normally only costs a replay of the log in memory.
 * The totals of the most recent filters are kept as well, until the log of their repository
 * changes.
 *
 * <p>Memory is bounded by the number of repositories whose logs are kept, beyond which the log not
 * asked for the longest is dropped. A log holds every file revision of its repository's commits
 * with their metrics, so it is about as large as the repository's history.
 *
 * <p>Logs only follow changes that come with new accumulated commits. Whatever else changes the
 * data they are built from, such as deleting a landscape, has to call {@link #invalidate} or {@link
 * #invalidateAll}.
 */
@ApplicationScoped
public class FilteredCommitMetricsService {

  private static final int MAX_KEPT_RESULTS = 64;

  private record RepositoryKey(String landscapeToken, String repositoryName) {}

  private record ResultKey(
      RepositoryKey repository, List<String> inclusions, List<String> exclusions) {}

  private record KeptResult(
      CommitMetricDeltaLog log, long version, Map<String, FilteredCommitMetricsDto> totals) {}

  private final int maxRepositories;

  /** Ordered by access, the log not asked for the longest first. */
  private final Map<RepositoryKey, CommitMetricDeltaLog> logs;

  private final Map<ResultKey, KeptResult> results =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<ResultKey, KeptResult> eldest) {
          return size() > MAX_KEPT_RESULTS;
        }
      };

  /**
   * Creates the service.
   *
   * @param maxRepositories Number of repositories whose logs are kept at most
   */
  @Inject
  public FilteredCommitMetricsService(
      @ConfigProperty(
              name = "explorviz.landscape.filtered-commit-metrics.max-repositories",
              defaultValue = "16")
          final int maxRepositories) {
    this.maxRepositories = Math.max(1, maxRepositories);
    this.logs =
        new LinkedHashMap<>(16, 0.75f, true) {
          @Override
          protected boolean removeEldestEntry(
              final Map.Entry<RepositoryKey, CommitMetricDeltaLog> eldest) {
            return size() > FilteredCommitMetricsService.this.maxRepositories;
          }
        };
  }

  /**
   * The metric totals of every commit of the repository that has accumulated metrics, over the
   * files the expressions keep. Commits whose files are not all analyzed yet are left out.
   *
   * @param inclusionExpressions Expressions of which a kept file must match one, if any is set
   * @param exclusionExpressions Expressions of which a kept file must match none
   * @return The totals by commit hash
   */
  public Map<String, FilteredCommitMetricsDto> computeTotals(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final List<String> inclusionExpressions,
      final List<String> exclusionExpressions) {
    final RepositoryKey repository = new RepositoryKey(landscapeToken, repositoryName);
    final ResultKey resultKey =
        new ResultKey(repository, normalize(inclusionExpressions), normalize(exclusionExpressions));
    final FilePathFilter filter = FilePathFilter.of(resultKey.inclusions(), resultKey.exclusions());

    final CommitMetricDeltaLog log = logFor(repository);
    synchronized (log) {
      log.update(session);

      final KeptResult kept;
      synchronized (results) {
        kept = results.get(resultKey);
      }
      if (kept != null && kept.log() == log && kept.version() == log.version()) {
        return kept.totals();
      }

      final Map<String, FilteredCommitMetricsDto> totals = log.replay(filter::keeps);
      synchronized (results) {
        results.put(resultKey, new KeptResult(log, log.version(), totals));
      }
      return totals;
    }
  }

  /** Drops what is kept for the landscape. To be called after its data changed. */
  public void invalidate(final String landscapeToken) {
    synchronized (logs) {
      logs.keySet().removeIf(key -> key.landscapeToken().equals(landscapeToken));
    }
    synchronized (results) {
      results.keySet().removeIf(key -> key.repository().landscapeToken().equals(landscapeToken));
    }
  }

  /** Drops everything that is kept. To be called after the data of unknown landscapes changed. */
  public void invalidateAll() {
    synchronized (logs) {
      logs.clear();
    }
    synchronized (results) {
      results.clear();
    }
  }

  private CommitMetricDeltaLog logFor(final RepositoryKey repository) {
    synchronized (logs) {
      return logs.computeIfAbsent(
          repository, key -> new CommitMetricDeltaLog(key.landscapeToken(), key.repositoryName()));
    }
  }

  /** Expressions as the filter reads them, so that equivalent filters share their totals. */
  private static List<String> normalize(final List<String> expressions) {
    if (expressions == null) {
      return List.of();
    }
    return expressions.stream()
        .filter(Objects::nonNull)
        .map(String::strip)
        .filter(expression -> !expression.isEmpty())
        .toList();
  }
}
