package net.explorviz.landscape.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.quarkus.grpc.GrpcService;
import io.smallrye.common.annotation.Blocking;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.inject.Inject;
import java.util.List;
import net.explorviz.landscape.demo.DemoMode;
import net.explorviz.landscape.proto.FileData;
import net.explorviz.landscape.proto.FileDataService;
import net.explorviz.landscape.repository.CommitMetricsAccumulator;
import net.explorviz.landscape.repository.PendingMetricsCommitTracker;
import net.explorviz.landscape.repository.StaticStructureCache;
import net.explorviz.landscape.util.GrpcExceptionMapper;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;
import org.neo4j.ogm.transaction.Transaction;

@GrpcService
public class FileDataServiceImpl implements FileDataService {

  @Inject DemoMode demoMode;

  @Inject SessionFactory sessionFactory;
  @Inject FileDataBatchWriter fileDataBatchWriter;
  @Inject CommitMetricsAccumulator commitMetricsAccumulator;
  @Inject PendingMetricsCommitTracker pendingMetricsCommitTracker;
  @Inject StaticStructureCache staticStructureCache;

  @Blocking
  @Override
  public Uni<Empty> persistFile(final FileData request) {
    if (demoMode.isEnabled()) {
      return Uni.createFrom()
          .failure(Status.PERMISSION_DENIED.withDescription(DemoMode.MESSAGE).asRuntimeException());
    }
    return persistBatch(List.of(request));
  }

  /**
   * Client-streaming variant: accepts a stream of {@link FileData} messages for an entire commit,
   * collects them, and persists the whole set in a single Neo4j transaction using batched UNWIND
   * Cypher queries.
   */
  @Override
  public Uni<Empty> persistFiles(final Multi<FileData> request) {
    if (demoMode.isEnabled()) {
      return Uni.createFrom()
          .failure(Status.PERMISSION_DENIED.withDescription(DemoMode.MESSAGE).asRuntimeException());
    }
    return request
        .collect()
        .asList()
        .emitOn(Infrastructure.getDefaultWorkerPool())
        .onItem()
        .transformToUni(this::persistBatch);
  }

  private Uni<Empty> persistBatch(final List<FileData> files) {
    try {
      return persistBatchAndUpdateMetrics(files);
    } finally {
      // The files, their metrics and their directories are what a static structure consists of.
      files.stream()
          .map(FileData::getLandscapeToken)
          .distinct()
          .forEach(staticStructureCache::invalidate);
    }
  }

  private Uni<Empty> persistBatchAndUpdateMetrics(final List<FileData> files) {
    final Session session = sessionFactory.openSession();
    String landscapeToken = null;
    String repoName = null;
    try (Transaction tx = session.beginTransaction()) {
      fileDataBatchWriter.persistBatch(session, files);
      if (!files.isEmpty()) {
        landscapeToken = files.get(0).getLandscapeToken();
        repoName = files.get(0).getRepositoryName();
      }
      tx.commit();
    } catch (Exception e) {
      final String context =
          files.isEmpty()
              ? "empty batch"
              : files.size()
                  + " files for repo '"
                  + files.get(0).getRepositoryName()
                  + "', landscape '"
                  + files.get(0).getLandscapeToken()
                  + "'";
      return Uni.createFrom().failure(GrpcExceptionMapper.mapToGrpcException(e, context));
    }

    if (landscapeToken != null) {
      updatePendingCommitMetrics(session, landscapeToken, repoName);
    }

    return Uni.createFrom().item(Empty.getDefaultInstance());
  }

  private void updatePendingCommitMetrics(
      final Session session, final String landscapeToken, final String repoName) {
    try (Transaction tx = session.beginTransaction()) {
      commitMetricsAccumulator.updatePendingForTrackedCommit(session, landscapeToken, repoName);
      tx.commit();
    } catch (RuntimeException e) {
      // The commit may be flagged as accumulated although its metrics were rolled back.
      pendingMetricsCommitTracker.invalidate(landscapeToken, repoName);
      throw e;
    } finally {
      session.clear();
    }
  }
}
