package net.explorviz.landscape.messaging.service;

import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.explorviz.landscape.messaging.telemetry.KnownTelemetryEntities;
import net.explorviz.landscape.repository.DirectoryIdCache;
import net.explorviz.landscape.repository.FilteredCommitMetricsService;
import net.explorviz.landscape.repository.LandscapeRepository;
import net.explorviz.landscape.repository.PendingMetricsCommitTracker;
import net.explorviz.landscape.repository.StaticStructureCache;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

@ApplicationScoped
public class LandscapeDeletionService {

  @Inject LandscapeRepository landscapeRepository;

  @Inject DirectoryIdCache directoryIdCache;

  @Inject PendingMetricsCommitTracker pendingMetricsCommitTracker;

  @Inject StaticStructureCache staticStructureCache;

  @Inject FilteredCommitMetricsService filteredCommitMetricsService;

  @Inject KnownTelemetryEntities knownTelemetryEntities;

  @Inject SessionFactory sessionFactory;

  public void deleteLandscapeData(final String landscapeTokenId) {
    final Session session = sessionFactory.openSession();

    // Deliberately not wrapped in a transaction: the deletion commits in batches.
    try {
      // Deleted directories must not be resolved from memory by a later analysis.
      directoryIdCache.clear();
      pendingMetricsCommitTracker.invalidateLandscape(landscapeTokenId);
      landscapeRepository.deleteLandscapeData(session, landscapeTokenId);
      Log.infof("Deleted landscape data for token %s", landscapeTokenId);
    } catch (Exception e) {
      Log.errorf(e, "Failed to delete landscape data for token %s", landscapeTokenId);
      throw e;
    } finally {
      // Also after a failure, as the batches deleted until then are gone.
      staticStructureCache.invalidate(landscapeTokenId);
      filteredCommitMetricsService.invalidate(landscapeTokenId);
      // Telemetry that arrives from now on has to create its entities again.
      knownTelemetryEntities.forgetLandscape(landscapeTokenId);
    }
  }
}
