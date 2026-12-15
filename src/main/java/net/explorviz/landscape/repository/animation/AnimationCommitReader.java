package net.explorviz.landscape.repository.animation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import net.explorviz.landscape.ogm.Commit;
import net.explorviz.landscape.util.CommitFirstParentFilter;
import org.neo4j.ogm.model.Result;
import org.neo4j.ogm.session.Session;

/**
 * Reads the commits that the animation replays: the first-parent history of one branch, as {@code
 * git log --first-parent <branch>} lists it, oldest first.
 */
public final class AnimationCommitReader {

  public record CommitMeta(String hash, long authorDate) {}

  private AnimationCommitReader() {}

  /**
   * Returns the first-parent history of {@code branchName}, limited to the commits authored within
   * the given range (0 leaves a bound open). Without a branch name, the branch with the most
   * commits is used, as the commit tree selects it by default. An unknown branch has no commits.
   */
  public static List<CommitMeta> fetchOrderedCommits(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String branchName,
      final long rangeFrom,
      final long rangeTo) {
    // Load the complete lineage before applying the date range: the branch head can be
    // outside the requested window, the history continues into the branch it was forked from,
    // and a merged side branch must stay excluded.
    final Result result =
        session.query(
            """
            MATCH (:Landscape {tokenId: $tokenId})
              -[:CONTAINS]->(:Repository {name: $repoName})
              -[:CONTAINS]->(c:Commit)
            OPTIONAL MATCH (c)-[:BELONGS_TO]->(b:Branch)
            OPTIONAL MATCH (c)-[:HAS_FIRST_PARENT]->(parent:Commit)
            RETURN c.hash AS hash, c.authorDate AS authorDate, c.commitDate AS commitDate,
              b.name AS branch, parent.hash AS parentHash
            """,
            Map.of("tokenId", landscapeToken, "repoName", repositoryName));

    final Map<String, Commit> commitsByHash = new HashMap<>();
    final Map<String, List<Commit>> commitsByBranch = new HashMap<>();
    final Map<String, String> parentHashes = new HashMap<>();
    result.forEach(
        row -> {
          final String hash = (String) row.get("hash");
          final Commit commit = commitsByHash.computeIfAbsent(hash, Commit::new);
          if (row.get("authorDate") instanceof Number date) {
            commit.setAuthorDate(Instant.ofEpochMilli(date.longValue()));
          }
          if (row.get("commitDate") instanceof Number date) {
            commit.setCommitDate(Instant.ofEpochMilli(date.longValue()));
          }
          if (row.get("branch") instanceof String branch) {
            commitsByBranch.computeIfAbsent(branch, ignored -> new ArrayList<>()).add(commit);
          }
          if (row.get("parentHash") instanceof String parentHash) {
            parentHashes.put(hash, parentHash);
          }
        });
    parentHashes.forEach(
        (hash, parentHash) ->
            commitsByHash.get(hash).setFirstParentCommit(commitsByHash.get(parentHash)));

    final List<Commit> branchCommits =
        branchName == null || branchName.isBlank()
            ? branchWithMostCommits(commitsByBranch)
            : commitsByBranch.getOrDefault(branchName, List.of());

    // The history is kept in its first-parent order rather than sorted by date, so a commit whose
    // author date precedes its parent's (after a rebase) is still replayed after its parent.
    return CommitFirstParentFilter.firstParentHistory(branchCommits).stream()
        .filter(commit -> commit.getAuthorDate() != null)
        .map(commit -> new CommitMeta(commit.getHash(), commit.getAuthorDate().toEpochMilli()))
        .filter(commit -> commit.authorDate() != 0)
        .filter(commit -> rangeFrom == 0 || commit.authorDate() >= rangeFrom)
        .filter(commit -> rangeTo == 0 || commit.authorDate() <= rangeTo)
        .toList();
  }

  private static List<Commit> branchWithMostCommits(final Map<String, List<Commit>> branches) {
    return branches.entrySet().stream()
        .max(
            Comparator.comparingInt(
                    (Entry<String, List<Commit>> branch) -> branch.getValue().size())
                .thenComparing(Entry::getKey, Comparator.reverseOrder()))
        .map(Entry::getValue)
        .orElse(List.of());
  }
}
