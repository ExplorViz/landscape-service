package net.explorviz.landscape.repository.rename;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.repository.FileLineages;
import net.explorviz.landscape.repository.FileLineages.CommitLink;
import net.explorviz.landscape.repository.FileLineages.RenameEvent;
import net.explorviz.landscape.repository.SocialMetricsRepository;
import org.neo4j.ogm.session.Session;

/**
 * Resolves the files that were renamed between two commits of a repository from the renames git
 * detected for the commits in between. Unlike a comparison of file contents, this also pairs files
 * that were moved and changed.
 *
 * <p>The renames are followed from the older to the newer commit by {@link FileLineages}. As the
 * order of the compared commits is not known, both directions are tried; renames found from the
 * first to the second commit take precedence.
 */
@ApplicationScoped
public class CommitRenameResolverFactory {

  private static final String QUERY_FILE_PATHS =
      """
      MATCH (f:FileRevision) WHERE id(f) IN $ids
      RETURN id(f) AS id, f.filePath AS filePath
      """;

  @Inject SocialMetricsRepository socialMetricsRepository;

  /** Creates a resolver for the renames between the given commits of a repository. */
  public BuildingRenameResolver between(
      final Session session,
      final String token,
      final String repositoryName,
      final String firstCommitHash,
      final String secondCommitHash) {
    return (removed, added) ->
        resolve(session, token, repositoryName, firstCommitHash, secondCommitHash, removed, added);
  }

  private Optional<Map<String, String>> resolve(
      final Session session,
      final String token,
      final String repositoryName,
      final String firstCommitHash,
      final String secondCommitHash,
      final Collection<BuildingDto> removed,
      final Collection<BuildingDto> added) {

    final List<RenameEvent> renames =
        socialMetricsRepository.getRenames(session, token, repositoryName);
    if (renames.isEmpty()) {
      return Optional.empty();
    }
    final List<CommitLink> commitLinks =
        socialMetricsRepository.getCommitLinks(session, token, repositoryName);
    final Optional<Long> firstCommitId = commitId(commitLinks, firstCommitHash);
    final Optional<Long> secondCommitId = commitId(commitLinks, secondCommitHash);
    if (firstCommitId.isEmpty() || secondCommitId.isEmpty()) {
      return Optional.empty();
    }

    final Map<String, String> removedIdByPath = idsByPath(session, removed);
    final Map<String, String> addedIdByPath = idsByPath(session, added);

    final Map<String, String> renamedIds = new HashMap<>();
    final Set<String> claimed = new HashSet<>();

    // first -> second: the paths of the removed files, followed up to the second commit
    final FileLineages forward =
        FileLineages.resolve(commitLinks, renames, secondCommitHash, addedIdByPath.keySet());
    removedIdByPath.forEach(
        (oldPath, removedId) ->
            firstMatch(forward, oldPath, firstCommitId.get(), addedIdByPath, claimed)
                .ifPresent(addedId -> renamedIds.put(removedId, addedId)));

    // second -> first: should the second commit be the older one
    final FileLineages backward =
        FileLineages.resolve(commitLinks, renames, firstCommitHash, removedIdByPath.keySet());
    final Set<String> pairedRemoved = new HashSet<>(renamedIds.keySet());
    addedIdByPath.forEach(
        (newPath, addedId) -> {
          if (claimed.contains(addedId)) {
            return;
          }
          firstMatch(backward, newPath, secondCommitId.get(), removedIdByPath, pairedRemoved)
              .ifPresent(
                  removedId -> {
                    renamedIds.put(removedId, addedId);
                    claimed.add(addedId);
                  });
        });
    return Optional.of(renamedIds);
  }

  /** The first unclaimed id among the paths that {@code path} at the given commit leads to. */
  private static Optional<String> firstMatch(
      final FileLineages lineages,
      final String path,
      final long commitId,
      final Map<String, String> idByPath,
      final Set<String> claimed) {
    if (!lineages.trackedPaths().contains(path)) {
      return Optional.empty();
    }
    for (final String currentPath : lineages.currentPathsOf(path, commitId)) {
      final String id = idByPath.get(currentPath);
      if (id != null && claimed.add(id)) {
        return Optional.of(id);
      }
    }
    return Optional.empty();
  }

  private static Optional<Long> commitId(final List<CommitLink> commitLinks, final String hash) {
    return commitLinks.stream()
        .filter(link -> hash.equals(link.hash()))
        .map(CommitLink::commitId)
        .findFirst();
  }

  private static Map<String, String> idsByPath(
      final Session session, final Collection<BuildingDto> buildings) {
    final List<Long> ids =
        buildings.stream().map(building -> Long.parseLong(building.flatBaseModel().id())).toList();
    final Map<String, String> idByPath = new HashMap<>();
    if (ids.isEmpty()) {
      return idByPath;
    }
    session
        .query(QUERY_FILE_PATHS, Map.of("ids", ids))
        .queryResults()
        .forEach(
            row -> {
              if (row.get("filePath") instanceof String path) {
                idByPath.put(path, String.valueOf(((Number) row.get("id")).longValue()));
              }
            });
    return idByPath;
  }
}
