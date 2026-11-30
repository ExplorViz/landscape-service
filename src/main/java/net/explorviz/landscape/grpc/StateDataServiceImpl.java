package net.explorviz.landscape.grpc;

import io.grpc.Status;
import io.quarkus.grpc.GrpcService;
import io.smallrye.common.annotation.Blocking;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.explorviz.landscape.demo.DemoMode;
import net.explorviz.landscape.ogm.Application;
import net.explorviz.landscape.ogm.Branch;
import net.explorviz.landscape.ogm.Commit;
import net.explorviz.landscape.ogm.Directory;
import net.explorviz.landscape.ogm.Landscape;
import net.explorviz.landscape.ogm.Repository;
import net.explorviz.landscape.proto.StateData;
import net.explorviz.landscape.proto.StateDataRequest;
import net.explorviz.landscape.proto.StateDataService;
import net.explorviz.landscape.repository.ApplicationRepository;
import net.explorviz.landscape.repository.BranchRepository;
import net.explorviz.landscape.repository.CommitFileRevisionCache;
import net.explorviz.landscape.repository.CommitRepository;
import net.explorviz.landscape.repository.DirectoryIdCache;
import net.explorviz.landscape.repository.DirectoryRepository;
import net.explorviz.landscape.repository.FileRevisionIdCache;
import net.explorviz.landscape.repository.LandscapeRepository;
import net.explorviz.landscape.repository.PendingMetricsCommitTracker;
import net.explorviz.landscape.repository.RepositoryRepository;
import net.explorviz.landscape.repository.StaticStructureCache;
import net.explorviz.landscape.util.GrpcExceptionMapper;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;
import org.neo4j.ogm.transaction.Transaction;

@GrpcService
public class StateDataServiceImpl implements StateDataService {

  @Inject DemoMode demoMode;

  @Inject SessionFactory sessionFactory;

  @Inject ApplicationRepository applicationRepository;

  @Inject BranchRepository branchRepository;

  @Inject CommitFileRevisionCache commitFileRevisionCache;

  @Inject CommitRepository commitRepository;

  @Inject DirectoryRepository directoryRepository;

  @Inject DirectoryIdCache directoryIdCache;

  @Inject PendingMetricsCommitTracker pendingMetricsCommitTracker;

  @Inject FileRevisionIdCache fileRevisionIdCache;

  @Inject LandscapeRepository landscapeRepository;

  @Inject RepositoryRepository repositoryRepository;

  @Inject StaticStructureCache staticStructureCache;

  @Blocking
  @Override
  public Uni<StateData> getStateData(final StateDataRequest request) {
    if (demoMode.isEnabled()) {
      return Uni.createFrom()
          .failure(Status.PERMISSION_DENIED.withDescription(DemoMode.MESSAGE).asRuntimeException());
    }
    final Session session = sessionFactory.openSession();
    try (Transaction tx = session.beginTransaction()) {
      saveStateData(session, request);
      tx.commit();

      fileRevisionIdCache.clear();
      commitFileRevisionCache.clear();
      directoryIdCache.clear();
      // The first commit of the new analysis then scans the repository for commits that a
      // previous analysis left without accumulated metrics.
      pendingMetricsCommitTracker.invalidate(
          request.getLandscapeToken(), request.getRepositoryName());

      final StateData.Builder stateDataBuilder = StateData.newBuilder();
      if (!request.getSkipLatestCommitLookup()) {
        final String commitId =
            commitRepository
                .findLatestFullyPersistedCommit(
                    session,
                    request.getRepositoryName(),
                    request.getLandscapeToken(),
                    request.getBranchName(),
                    new ArrayList<>(request.getApplicationPathsMap().keySet()))
                .map(Commit::getHash)
                .orElse("");
        stateDataBuilder.setCommitId(commitId);
      }

      return Uni.createFrom().item(stateDataBuilder.build());
    } catch (Exception e) {
      return Uni.createFrom().failure(GrpcExceptionMapper.mapToGrpcException(e, request));
    } finally {
      session.clear();
      // The state of an analysis names the applications (cities) of the repository.
      staticStructureCache.invalidate(request.getLandscapeToken());
    }
  }

  public void saveStateData(final Session session, final StateDataRequest stateData) {
    final Landscape landscape =
        landscapeRepository.getOrCreateLandscape(session, stateData.getLandscapeToken());

    final Repository repository =
        repositoryRepository.getOrCreateRepository(
            session, stateData.getRepositoryName(), stateData.getLandscapeToken());
    landscape.addRepository(repository);

    final Branch branch =
        branchRepository.getOrCreateBranch(
            session,
            stateData.getBranchName(),
            stateData.getRepositoryName(),
            stateData.getLandscapeToken());

    repository.addBranch(branch);

    if (!stateData.getRepositoryUrl().isBlank()) {
      repository.setRemoteUrl(stateData.getRepositoryUrl());
    }

    if (repository.getRootDirectory() == null) {
      final Directory repoRootDirectory = new Directory(stateData.getRepositoryName());
      repository.setRootDirectory(repoRootDirectory);
    }

    session.save(List.of(repository, landscape));

    stateData
        .getApplicationPathsMap()
        .forEach(
            (final String applicationName, final String applicationPath) -> {
              final Application application =
                  applicationRepository
                      .findApplicationByNameAndLandscapeToken(
                          session, applicationName, stateData.getLandscapeToken())
                      .orElse(new Application(applicationName));
              landscape.addApplication(application);

              final Directory existingAppRoot = application.getRootDirectory();
              final Directory applicationRootDirectory;
              if (existingAppRoot != null
                  && !Application.ROOT_NAME_PLACEHOLDER_RUNTIME.equals(existingAppRoot.getName())) {
                applicationRootDirectory = existingAppRoot;
              } else {
                applicationRootDirectory =
                    directoryRepository.createDirectoryStructureAndReturnLastDirStaticData(
                        session,
                        (repository.getName() + "/" + applicationPath).split("/"),
                        stateData.getRepositoryName(),
                        stateData.getLandscapeToken());

                if (existingAppRoot != null
                    && !Objects.equals(existingAppRoot.getId(), applicationRootDirectory.getId())) {
                  directoryRepository.mergeDirectories(
                      session, existingAppRoot.getId(), applicationRootDirectory.getId());
                }
              }

              application.setRootDirectory(applicationRootDirectory);
              session.save(application);
              session.clear();
            });

    session.save(List.of(repository, landscape));
  }
}
