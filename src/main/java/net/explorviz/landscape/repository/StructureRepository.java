package net.explorviz.landscape.repository;

import static net.explorviz.landscape.repository.StructureMapper.buildFlatLandscape;
import static net.explorviz.landscape.repository.animation.AnimationCommitReader.fetchOrderedCommits;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.RepositoryEvolutionSelectionDto;
import net.explorviz.landscape.api.v3.model.TypeOfAnalysis;
import net.explorviz.landscape.api.v3.model.landscape.AnimationFrameDeltaDto;
import net.explorviz.landscape.api.v3.model.landscape.AnimationFrameDto;
import net.explorviz.landscape.api.v3.model.landscape.AnimationSkeletonDto;
import net.explorviz.landscape.api.v3.model.landscape.AnimationWindowDeltaDto;
import net.explorviz.landscape.api.v3.model.landscape.AnimationWindowDto;
import net.explorviz.landscape.api.v3.model.landscape.BuildingChangeDto;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.api.v3.model.landscape.BuildingStateDto;
import net.explorviz.landscape.api.v3.model.landscape.CityDto;
import net.explorviz.landscape.api.v3.model.landscape.DistrictDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.animation.AnimationCommitReader.CommitMeta;
import net.explorviz.landscape.repository.animation.AnimationSkeletonReader;
import net.explorviz.landscape.repository.rename.CommitRenameResolverFactory;
import net.explorviz.landscape.repository.rename.LandscapeRenameDetector;
import net.explorviz.landscape.repository.rename.LandscapeRenames;
import net.explorviz.landscape.util.otel.SpanFactory;
import org.neo4j.ogm.model.Result;
import org.neo4j.ogm.session.Session;

@ApplicationScoped
public class StructureRepository {

  @Inject Tracer tracer;
  @Inject CommitRenameResolverFactory commitRenameResolverFactory;

  private static final FlatLandscapeMerger LANDSCAPE_MERGER = new FlatLandscapeMerger();

  private record WalkState(
      int frameIndex,
      Map<String, Integer> lastChangeOrdinal,
      Map<String, Long> lastChangeDate,
      Map<String, String> present,
      int targetId) {}

  private final Map<String, WalkState> walkStateCache = new ConcurrentHashMap<>();

  public record StaticDataRequest(
      String landscapeToken, String repositoryName, String commitHash) {}

  public record CombinedStaticDataRequest(
      String landscapeToken,
      String repositoryName,
      String firstCommitHash,
      String secondCommitHash) {}

  public boolean hasData(final Session session, final String landscapeToken) {
    return Boolean.TRUE.equals(
        session.queryForObject(
            Boolean.class,
            """
            RETURN EXISTS {
              MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Repository)
                -[:CONTAINS]->(:Commit)
            } OR EXISTS {
              MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Application|DatabaseSystem)
                -[:CONTAINS]->*(end:FileRevision|DatabaseSystem|RPCService|RPCClient|HTTPEndpoint|HTTPClient|GenericTelemetryEntity)
              WHERE end.telemetryKey IS NOT NULL
                AND NOT (:Commit)-[:CONTAINS]->(end)
            } AS hasData
            """,
            Map.of("tokenId", landscapeToken)));
  }

  @WithSpan
  public FlatLandscapeDto fetchFlatLandscapeForRuntimeData(
      final Session session, final String landscapeToken) {

    final String query =
        """
        MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(a:Application|DatabaseSystem)
        OPTIONAL MATCH (a)-[:HAS_ROOT]->(rootDir:Directory)

        MATCH p = (a)-[:CONTAINS]->*(n)
        WHERE
          (rootDir IS NULL OR n <> rootDir) // Application root shouldn't become a district
          AND EXISTS {
            MATCH (n)
              -[:CONTAINS]->*(end:FileRevision|DatabaseSystem|RPCService|RPCClient|HTTPEndpoint|HTTPClient|MessagingDestination|GenericTelemetryEntity)
            WHERE
              end.telemetryKey IS NOT NULL
              AND NOT (:Commit)-[:CONTAINS]->(end)
          }

        // Remove application root directory from path, as it should not become a district.
        WITH a, n, [x IN nodes(p) WHERE coalesce(x <> rootDir, true)] AS pathNodes

        WITH a, collect(DISTINCT n) AS allMatchedNodes, collect(DISTINCT pathNodes) AS matches

        UNWIND matches AS pathNodes
        WITH a, allMatchedNodes, pathNodes, last(pathNodes) AS n

        // Determine child IDs, where only previously matched nodes should qualify.
        WITH *, [(n)-[:CONTAINS]->(c) WHERE c IN allMatchedNodes | id(c)] AS childrenIds

        RETURN
          id(n) AS id,
          labels(n) AS labels,
          properties(n) AS properties,
          n.name AS name,
          string.join([node IN pathNodes[1..] | node.name], "/") as fqn,
          id(a) AS cityId,
          childrenIds,
          id(pathNodes[-2]) AS parentId
        """;

    final Map<String, Serializable> params = Map.of("tokenId", landscapeToken);

    final Span span = SpanFactory.startNeo4jSpan(tracer, "MATCH", query, params);
    final Result result = session.query(query, params);
    span.end();

    return buildFlatLandscape(landscapeToken, result, TypeOfAnalysis.RUNTIME);
  }

  /**
   * Static structure for an arbitrary number of (repository, commit) pairs. Every entry of {@code
   * $requests} carries a {@code key} that tags the rows it produces, so a whole batch of pairs is
   * served by a single round-trip.
   *
   * <p>The file revisions of each commit are collected first. The directory tree of the
   * repository's applications is then walked <em>down</em> from the application roots, and a file
   * revision is only kept if it belongs to the commit (hash lookup). Walking up from the file
   * revisions instead would expand every incoming {@code CONTAINS} relationship of each file, and
   * these are dominated by the relationships of all commits that contain the unchanged file, i.e.
   * the work would grow with the number of commits of the repository. The size of the directory
   * tree does not depend on the number of commits.
   *
   * <p>The files are grouped by their directory, and the paths are only expanded into their
   * prefixes for the directories. Expanding the path of every file would yield one row per file and
   * level of nesting, most of them duplicates to be removed. The files are matched and collected
   * rather than gathered by a pattern comprehension per directory, which takes twice as long for
   * commits with few files in a repository with many file revisions.
   *
   * <p>Only the properties that are mapped into the response are returned. They are picked from the
   * property map of a node, which is read once, as looking up every key on the node itself is
   * notably slower for files with many metrics.
   */
  private static final String STATIC_STRUCTURE_QUERY =
      """
      CYPHER 25
      UNWIND $requests AS request
      MATCH (:Landscape {tokenId: $tokenId})
        -[:CONTAINS]->(repo:Repository {name: request.repositoryName})
        -[:CONTAINS]->(c:Commit {hash: request.commitHash})
      MATCH (c)-[:CONTAINS]->(f:FileRevision)
      WITH request, repo, collect(f) AS files

      // Applications of the repository. Their roots lie in the directory tree of the repository.
      // Should a repository not have a root directory, all applications of the landscape qualify.
      CALL (repo) {
        MATCH (repo)-[:HAS_ROOT]->(:Directory)
          ( ()-[:CONTAINS]->(:Directory) )* (appRoot:Directory)<-[:HAS_ROOT]-(a:Application)
        RETURN a, appRoot
        UNION
        MATCH (:Landscape {tokenId: $tokenId})
          -[:CONTAINS]->(a:Application)-[:HAS_ROOT]->(appRoot:Directory)
        WHERE NOT EXISTS { (repo)-[:HAS_ROOT]->(:Directory) }
        RETURN a, appRoot
      }
      WITH request, files, a, appRoot

      // Directories below the application root, each with its files of the commit. The application
      // root itself is dropped from the path, as it should not become a district.
      MATCH chain = (appRoot) ( ()-[:CONTAINS]->(:Directory) )* (directory:Directory)
      MATCH (directory)-[:CONTAINS]->(file:FileRevision)
      WHERE file IN files
      WITH request, a, chain, collect(file) AS directoryFiles
      WITH request.key AS resultKey, a, directoryFiles, [a] + nodes(chain)[1..] AS pathToDirectory
      WITH *, [node IN pathToDirectory[1..] | node.name] AS directoryNames

      // Every prefix of the path to a directory and every file of the directory denotes one node
      // of the resulting landscape. Directories that have no file of the commit below them are
      // never reached. Prefixes shared by several directories are removed below.
      CALL (pathToDirectory, directoryNames, directoryFiles) {
        UNWIND range(0, size(pathToDirectory) - 1) AS depth
        RETURN
          pathToDirectory[depth] AS n,
          CASE depth WHEN 0 THEN null ELSE pathToDirectory[depth - 1] END AS parent,
          string.join(directoryNames[0..depth], "/") AS fqn
        UNION ALL
        UNWIND directoryFiles AS file
        RETURN
          file AS n,
          last(pathToDirectory) AS parent,
          string.join(directoryNames + file.name, "/") AS fqn
      }
      WITH DISTINCT resultKey, a, n, parent, fqn

      WITH *, properties(n) AS properties
      RETURN
        resultKey,
        id(n) AS id,
        labels(n) AS labels,
        {k IN keys(properties)
         WHERE k IN ['language', 'hash', 'telemetryKey', 'displayName'] OR k STARTS WITH 'metrics.'
         | k: properties[k]} AS properties,
        n.name AS name,
        fqn,
        id(a) AS cityId,
        id(parent) AS parentId
      """;

  private static final int STATIC_COMMIT_BATCH_SIZE = 25;

  private static final String SINGLE_RESULT_KEY = "single";
  private static final String FIRST_RESULT_KEY = "first";
  private static final String SECOND_RESULT_KEY = "second";

  public FlatLandscapeDto fetchFlatLandscapeForStaticData(
      final Session session, final StaticDataRequest request) {

    final Map<String, FlatLandscapeDto> landscapes =
        fetchStaticLandscapes(
            session,
            request.landscapeToken(),
            List.of(
                staticRequest(SINGLE_RESULT_KEY, request.repositoryName(), request.commitHash())));

    return landscapeOrEmpty(landscapes, SINGLE_RESULT_KEY, request.landscapeToken());
  }

  public FlatLandscapeDto fetchCombinedFlatLandscape(
      final Session session, final CombinedStaticDataRequest request) {

    final Map<String, FlatLandscapeDto> landscapes =
        fetchStaticLandscapes(
            session,
            request.landscapeToken(),
            List.of(
                staticRequest(
                    FIRST_RESULT_KEY, request.repositoryName(), request.firstCommitHash()),
                staticRequest(
                    SECOND_RESULT_KEY, request.repositoryName(), request.secondCommitHash())));

    return mergeComparison(
        session,
        request.landscapeToken(),
        request.repositoryName(),
        request.firstCommitHash(),
        request.secondCommitHash(),
        landscapeOrEmpty(landscapes, FIRST_RESULT_KEY, request.landscapeToken()),
        landscapeOrEmpty(landscapes, SECOND_RESULT_KEY, request.landscapeToken()));
  }

  /**
   * Merges the landscapes of two compared commits. Renamed and moved districts and buildings are
   * detected, so that they are only shown once, under their name in the second commit.
   */
  private FlatLandscapeDto mergeComparison(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String firstCommitHash,
      final String secondCommitHash,
      final FlatLandscapeDto first,
      final FlatLandscapeDto second) {

    final LandscapeRenames renames =
        LandscapeRenameDetector.detect(
            first,
            second,
            commitRenameResolverFactory.between(
                session, landscapeToken, repositoryName, firstCommitHash, secondCommitHash));
    return LANDSCAPE_MERGER.merge(landscapeToken, first, second, renames);
  }

  /**
   * Loads structure for several repositories (each with either one commit or a pair for comparison)
   * and returns their union as one flat landscape. Intended for visualizing multiple repositories
   * together. All commits of the batch are read in a single query.
   */
  public FlatLandscapeDto fetchFlatLandscapeForEvolutionBatch(
      final Session session,
      final String landscapeToken,
      final List<RepositoryEvolutionSelectionDto> selections) {

    final List<Map<String, Object>> requests = new ArrayList<>();
    for (int i = 0; i < selections.size(); i++) {
      final RepositoryEvolutionSelectionDto selection = selections.get(i);
      final List<String> hashes = selection.commitHashes();
      for (int slot = 0; slot < hashes.size(); slot++) {
        requests.add(
            staticRequest(selectionKey(i, slot), selection.repositoryName(), hashes.get(slot)));
      }
    }

    final Map<String, FlatLandscapeDto> landscapes =
        fetchStaticLandscapes(session, landscapeToken, requests);

    final List<FlatLandscapeDto> parts = new ArrayList<>(selections.size());
    for (int i = 0; i < selections.size(); i++) {
      final FlatLandscapeDto first =
          landscapeOrEmpty(landscapes, selectionKey(i, 0), landscapeToken);

      if (selections.get(i).commitHashes().size() == 1) {
        parts.add(first);
      } else {
        parts.add(
            mergeComparison(
                session,
                landscapeToken,
                selections.get(i).repositoryName(),
                selections.get(i).commitHashes().get(0),
                selections.get(i).commitHashes().get(1),
                first,
                landscapeOrEmpty(landscapes, selectionKey(i, 1), landscapeToken)));
      }
    }
    return unionFlatLandscapes(landscapeToken, parts);
  }

  private Map<String, FlatLandscapeDto> fetchStaticLandscapes(
      final Session session,
      final String landscapeToken,
      final List<Map<String, Object>> requests) {

    if (requests.isEmpty()) {
      return Map.of();
    }

    final Result result =
        session.query(
            STATIC_STRUCTURE_QUERY, Map.of("tokenId", landscapeToken, "requests", requests));

    return StructureMapper.buildFlatLandscapesByKey(landscapeToken, result, TypeOfAnalysis.STATIC);
  }

  private static Map<String, Object> staticRequest(
      final String key, final String repositoryName, final String commitHash) {
    return Map.of("key", key, "repositoryName", repositoryName, "commitHash", commitHash);
  }

  private static String selectionKey(final int selectionIndex, final int commitSlot) {
    return selectionIndex + ":" + commitSlot;
  }

  private static FlatLandscapeDto landscapeOrEmpty(
      final Map<String, FlatLandscapeDto> landscapes,
      final String key,
      final String landscapeToken) {

    final FlatLandscapeDto landscape = landscapes.get(key);
    return landscape == null ? FlatLandscapeDto.newEmptyLandscape(landscapeToken) : landscape;
  }

  private FlatLandscapeDto unionFlatLandscapes(
      final String landscapeToken, final List<FlatLandscapeDto> parts) {

    final Map<String, CityDto> cities = new HashMap<>();
    final Map<String, DistrictDto> districts = new HashMap<>();
    final Map<String, BuildingDto> buildings = new HashMap<>();

    for (final FlatLandscapeDto part : parts) {
      cities.putAll(part.cities());
      districts.putAll(part.districts());
      buildings.putAll(part.buildings());
    }

    return new FlatLandscapeDto(landscapeToken, cities, districts, buildings);
  }

  public AnimationWindowDto fetchAnimationWindow(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String branchName,
      final int start,
      final int count,
      final int granularity,
      final String groupBy,
      final long bucketSize) {

    final List<CommitMeta> commits =
        fetchOrderedCommits(session, landscapeToken, repositoryName, branchName, 0, 0);

    final int commitCount = commits.size();
    if (commitCount == 0) {
      return new AnimationWindowDto(0, 0, List.of());
    }
    // final int granul = Math.max(1, granularity);
    final List<Integer> targets =
        "time".equals(groupBy)
            ? timeBucketTargets(commits, Math.max(1, bucketSize))
            : commitBucketTargets(commitCount, Math.max(1, granularity));

    final int totalFrames = targets.size();

    final int from = Math.max(0, start);
    if (from >= totalFrames) {
      return new AnimationWindowDto(totalFrames, totalFrames, List.of());
    }
    final int to = count < 0 ? totalFrames : Math.min(totalFrames, from + count);

    // Consecutive frames share a commit (target of one frame, baseline of the next), so every
    // commit is read once and in batches instead of once per frame and in separate round-trips.
    final Set<String> hashes = new LinkedHashSet<>();
    for (int i = from; i < to; i++) {
      hashes.add(commits.get(targets.get(i)).hash());
      if (i > 0) {
        hashes.add(commits.get(targets.get(i - 1)).hash());
      }
    }
    final Map<String, FlatLandscapeDto> landscapesByHash =
        fetchStaticLandscapesByCommit(session, landscapeToken, repositoryName, hashes);

    final FlatLandscapeDto emptyLandscape =
        new FlatLandscapeDto(landscapeToken, Map.of(), Map.of(), Map.of());

    final List<AnimationFrameDto> frames = new ArrayList<>();
    for (int i = from; i < to; i++) {
      final CommitMeta target = commits.get(targets.get(i));
      final FlatLandscapeDto targetLandscape =
          landscapeOrEmpty(landscapesByHash, target.hash(), landscapeToken);
      final FlatLandscapeDto baseline =
          i == 0
              ? emptyLandscape
              : landscapeOrEmpty(
                  landscapesByHash, commits.get(targets.get(i - 1)).hash(), landscapeToken);
      frames.add(
          new AnimationFrameDto(
              target.hash(),
              target.authorDate(),
              i,
              LANDSCAPE_MERGER.merge(landscapeToken, baseline, targetLandscape)));
    }
    return new AnimationWindowDto(totalFrames, from, frames);
  }

  /** Reads the static structure of the given commits of one repository, keyed by commit hash. */
  private Map<String, FlatLandscapeDto> fetchStaticLandscapesByCommit(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final Collection<String> commitHashes) {

    final Map<String, FlatLandscapeDto> landscapes = new HashMap<>();
    final List<Map<String, Object>> batch = new ArrayList<>();
    for (final String hash : commitHashes) {
      batch.add(staticRequest(hash, repositoryName, hash));
      if (batch.size() == STATIC_COMMIT_BATCH_SIZE) {
        landscapes.putAll(fetchStaticLandscapes(session, landscapeToken, batch));
        batch.clear();
      }
    }
    landscapes.putAll(fetchStaticLandscapes(session, landscapeToken, batch));
    return landscapes;
  }

  public AnimationWindowDeltaDto fetchAnimationDeltaWindow(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String branchName,
      final int start,
      final int count,
      final int granularity,
      final String groupBy,
      final long bucketSize,
      final long agingWindow,
      final long rangeFrom,
      final long rangeTo) {

    final List<CommitMeta> commits =
        fetchOrderedCommits(
            session, landscapeToken, repositoryName, branchName, rangeFrom, rangeTo);
    final int commitCount = commits.size();
    if (commitCount == 0) {
      return new AnimationWindowDeltaDto(0, 0, List.of());
    }

    final List<Integer> targets =
        "time".equals(groupBy)
            ? timeBucketTargets(commits, Math.max(1, bucketSize))
            : commitBucketTargets(commitCount, Math.max(1, granularity));

    final int totalFrames = targets.size();
    final int from = Math.max(0, start);
    if (from >= totalFrames) {
      return new AnimationWindowDeltaDto(totalFrames, totalFrames, List.of());
    }
    final int to = count < 0 ? totalFrames : Math.min(totalFrames, from + count);

    final boolean timeMode = "time".equals(groupBy);
    final long bucket = Math.max(1, bucketSize);
    final long firstTs = commits.get(0).authorDate();
    final long lastTs = commits.get(commits.size() - 1).authorDate();

    final String cacheKey =
        landscapeToken
            + '|'
            + repositoryName
            + '|'
            + groupBy
            + '|'
            + granularity
            + '|'
            + bucket
            + '|'
            + agingWindow;
    final WalkState cached = walkStateCache.get(cacheKey);

    final int walkFrom;
    final Map<String, Integer> lastChangeOrdinal;
    final Map<String, Long> lastChangeDate;
    Map<String, String> prevPresent;
    int prevTargetId;
    final int lookback = Math.max(1, lookbackFrames(commits, targets, from, timeMode, agingWindow));
    final int minStart = Math.max(0, from - lookback);

    if (cached != null && cached.frameIndex() < from && cached.frameIndex() + 1 >= minStart) {
      walkFrom = cached.frameIndex() + 1;
      lastChangeOrdinal = new HashMap<>(cached.lastChangeOrdinal());
      lastChangeDate = new HashMap<>(cached.lastChangeDate());
      prevPresent = cached.present();
      prevTargetId = cached.targetId();
    } else {
      walkFrom = minStart;
      lastChangeOrdinal = new HashMap<>();
      lastChangeDate = new HashMap<>();
      prevPresent = Map.of();
      prevTargetId = minStart > 0 ? targets.get(minStart - 1) : -1;
    }

    final List<String> neededHashes = new ArrayList<>();
    for (int i = walkFrom; i < to; i++) {
      neededHashes.add(commits.get(targets.get(i)).hash());
    }
    final Map<String, Map<String, String>> presentByCommit =
        fetchPresentSets(session, landscapeToken, repositoryName, neededHashes);

    final List<AnimationFrameDeltaDto> frames = new ArrayList<>();
    for (int i = walkFrom; i < to; i++) {
      final CommitMeta target = commits.get(targets.get(i));
      final int frameCommitCount = targets.get(i) - prevTargetId;
      final long tsFrom;
      final long tsTo;
      if (timeMode) {
        tsFrom = firstTs + bucket * i;
        tsTo = Math.min(firstTs + bucket * (i + 1L), lastTs);
      } else {
        tsFrom = commits.get(Math.max(0, prevTargetId + 1)).authorDate();
        tsTo = target.authorDate();
      }
      final Map<String, String> curPresent = presentByCommit.getOrDefault(target.hash(), Map.of());
      final List<BuildingChangeDto> changes = diffPresentSets(prevPresent, curPresent);

      for (final BuildingChangeDto change : changes) {
        if (CommitComparison.REMOVED.toString().equals(change.action())) {
          lastChangeOrdinal.remove(change.fqn());
          lastChangeDate.remove(change.fqn());
        } else {
          lastChangeOrdinal.put(change.fqn(), i);
          lastChangeDate.put(change.fqn(), target.authorDate());
        }
      }

      if (i == from) {
        frames.add(
            new AnimationFrameDeltaDto(
                target.hash(),
                target.authorDate(),
                i,
                true,
                tsFrom,
                tsTo,
                frameCommitCount,
                buildKeyframeState(curPresent, lastChangeOrdinal, lastChangeDate),
                changes));
      } else if (i > from) {
        frames.add(
            new AnimationFrameDeltaDto(
                target.hash(),
                target.authorDate(),
                i,
                false,
                tsFrom,
                tsTo,
                frameCommitCount,
                null,
                changes));
      }
      prevPresent = curPresent;
      prevTargetId = targets.get(i);
    }
    if (walkStateCache.size() > 8) {
      walkStateCache.clear();
    }
    walkStateCache.put(
        cacheKey,
        new WalkState(to - 1, lastChangeOrdinal, lastChangeDate, prevPresent, prevTargetId));
    return new AnimationWindowDeltaDto(totalFrames, from, frames);
  }

  private int lookbackFrames(
      final List<CommitMeta> commits,
      final List<Integer> targets,
      final int from,
      final boolean timeMode,
      final long agingWindow) {
    if (!timeMode) {
      return (int) Math.min(agingWindow, Integer.MAX_VALUE);
    }
    final long cutoff = commits.get(targets.get(from)).authorDate() - agingWindow;
    for (int i = from; i >= 0; i--) {
      if (commits.get(targets.get(i)).authorDate() <= cutoff) {
        return from - i;
      }
    }
    return from;
  }

  private Map<String, Map<String, String>> fetchPresentSets(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final Collection<String> commitHashes) {
    if (commitHashes.isEmpty()) {
      return Map.of();
    }
    final String query =
        """
        MATCH (:Landscape {tokenId: $tokenId})
          -[:CONTAINS]->(:Repository {name: $repoName})
          -[:CONTAINS]->(c:Commit)
        WHERE c.hash IN $hashes
        MATCH (c)-[:CONTAINS]->(f:FileRevision)
        RETURN c.hash AS hash, f.filePath AS fqn, f.hash AS fileHash
        """;

    final Result result =
        session.query(
            query,
            Map.of(
                "tokenId",
                landscapeToken,
                "repoName",
                repositoryName,
                "hashes",
                List.copyOf(commitHashes)));

    final Map<String, Map<String, String>> presentByCommit = new HashMap<>();
    result.forEach(
        row -> {
          final String hash = (String) row.get("hash");
          final String fqn = (String) row.get("fqn");
          if (hash == null || fqn == null) {
            return;
          }
          presentByCommit
              .computeIfAbsent(hash, key -> new HashMap<>())
              .put(fqn, (String) row.get("fileHash"));
        });
    return presentByCommit;
  }

  private List<BuildingChangeDto> diffPresentSets(
      final Map<String, String> prev, final Map<String, String> cur) {

    final List<BuildingChangeDto> changes = new ArrayList<>();
    cur.forEach(
        (fqn, fileHash) -> {
          final String prevHash = prev.get(fqn);
          if (prevHash == null) {
            changes.add(new BuildingChangeDto(fqn, CommitComparison.ADDED.toString()));
          } else if (!prevHash.equals(fileHash)) {
            changes.add(new BuildingChangeDto(fqn, CommitComparison.MODIFIED.toString()));
          }
        });
    prev.forEach(
        (fqn, fileHash) -> {
          if (!cur.containsKey(fqn)) {
            changes.add(new BuildingChangeDto(fqn, CommitComparison.REMOVED.toString()));
          }
        });
    return changes;
  }

  private List<BuildingStateDto> buildKeyframeState(
      final Map<String, String> present,
      final Map<String, Integer> lastChangeOrdinal,
      final Map<String, Long> lastChangeDate) {
    final List<BuildingStateDto> state = new ArrayList<>();
    present
        .keySet()
        .forEach(
            fqn ->
                state.add(
                    new BuildingStateDto(
                        fqn,
                        lastChangeOrdinal.getOrDefault(fqn, 0),
                        lastChangeDate.getOrDefault(fqn, 0L))));
    return state;
  }

  public AnimationSkeletonDto fetchAnimationSkeleton(
      final Session session,
      final String landscapeToken,
      final String repositoryName,
      final String branchName,
      final long rangeFrom,
      final long rangeTo) {
    final List<CommitMeta> commits =
        fetchOrderedCommits(
            session, landscapeToken, repositoryName, branchName, rangeFrom, rangeTo);
    return AnimationSkeletonReader.fetchSkeleton(session, landscapeToken, repositoryName, commits);
  }

  // Helper Functions
  private List<Integer> commitBucketTargets(final int commitCount, final int granul) {
    final int totalFrames = (commitCount + granul - 1) / granul;
    final List<Integer> targets = new ArrayList<>();
    for (int i = 0; i < totalFrames; i++) {
      targets.add(Math.min((i + 1) * granul, commitCount) - 1);
    }
    return targets;
  }

  private List<Integer> timeBucketTargets(final List<CommitMeta> commits, final long bucketSize) {
    final long t0 = commits.get(0).authorDate();
    final long tEnd = commits.get(commits.size() - 1).authorDate();
    final int frameCount = (int) Math.max(1, ((tEnd - t0) + bucketSize - 1) / bucketSize);
    final List<Integer> targets = new ArrayList<>();
    int cursor = 0;
    for (int i = 0; i < frameCount; i++) {
      final long intervalEnd = t0 + bucketSize * (i + 1L);
      while (cursor + 1 < commits.size() && commits.get(cursor + 1).authorDate() <= intervalEnd) {
        cursor++;
      }
      targets.add(cursor);
    }
    return targets;
  }

  /**
   * Persists a user-facing display name for a city without changing the identity {@code name} used
   * by telemetry MERGE.
   *
   * @return the effective display name, or {@code null} if no matching city exists in the landscape
   */
  public String renameCity(
      final Session session, final String landscapeToken, final long cityId, final String newName) {
    final Result result =
        session.query(
            """
            MATCH (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(city:Application|DatabaseSystem)
            WHERE id(city) = $cityId
            SET city.displayName = $name
            RETURN coalesce(city.displayName, city.name) AS name
            """,
            Map.of("tokenId", landscapeToken, "cityId", cityId, "name", newName));

    final Iterator<Map<String, Object>> rows = result.queryResults().iterator();
    if (!rows.hasNext()) {
      return null;
    }
    return (String) rows.next().get("name");
  }
}
