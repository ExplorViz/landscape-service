package net.explorviz.landscape.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.quarkus.grpc.GrpcService;
import io.smallrye.common.annotation.Blocking;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.List;
import net.explorviz.landscape.demo.DemoMode;
import net.explorviz.landscape.ogm.AnalysisRun;
import net.explorviz.landscape.ogm.Landscape;
import net.explorviz.landscape.ogm.Repository;
import net.explorviz.landscape.proto.AnalysisRunData;
import net.explorviz.landscape.proto.AnalysisRunService;
import net.explorviz.landscape.repository.LandscapeRepository;
import net.explorviz.landscape.repository.RepositoryRepository;
import net.explorviz.landscape.util.GrpcExceptionMapper;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;
import org.neo4j.ogm.transaction.Transaction;

/** Stores the runs of the code-analyzer with their configuration. */
@GrpcService
public class AnalysisRunServiceImpl implements AnalysisRunService {

  @Inject DemoMode demoMode;

  @Inject SessionFactory sessionFactory;

  @Inject LandscapeRepository landscapeRepository;

  @Inject RepositoryRepository repositoryRepository;

  @Blocking
  @Override
  public Uni<Empty> persistAnalysisRun(final AnalysisRunData request) {
    if (demoMode.isEnabled()) {
      return Uni.createFrom()
          .failure(Status.PERMISSION_DENIED.withDescription(DemoMode.MESSAGE).asRuntimeException());
    }
    final Session session = sessionFactory.openSession();
    try (Transaction tx = session.beginTransaction()) {
      final Landscape landscape =
          landscapeRepository.getOrCreateLandscape(session, request.getLandscapeToken());
      final Repository repository =
          repositoryRepository.getOrCreateRepository(
              session, request.getRepositoryName(), request.getLandscapeToken());
      landscape.addRepository(repository);
      session.save(List.of(repository, landscape));

      final Instant startTime =
          Instant.ofEpochSecond(
              request.getStartTime().getSeconds(), request.getStartTime().getNanos());
      session.save(new AnalysisRun(repository, startTime, request.getConfiguration()));
      tx.commit();
      return Uni.createFrom().item(Empty.getDefaultInstance());
    } catch (Exception e) {
      return Uni.createFrom()
          .failure(
              GrpcExceptionMapper.mapToGrpcException(
                  e,
                  "Could not persist the analysis run of repository %s in landscape %s."
                      .formatted(request.getRepositoryName(), request.getLandscapeToken())));
    } finally {
      session.clear();
    }
  }
}
