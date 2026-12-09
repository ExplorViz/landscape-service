package net.explorviz.landscape.messaging.telemetry;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import io.quarkus.logging.Log;
import io.smallrye.reactive.messaging.annotations.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.EnumMap;
import java.util.Map;
import net.explorviz.landscape.demo.DemoMode;
import net.explorviz.landscape.messaging.telemetry.handler.CodeTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.DatabaseTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.GenericTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.HttpClientTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.HttpServerTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.MessagingTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.RpcClientTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.RpcServerTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.TelemetryHandler;
import net.explorviz.landscape.proto.TelemetryEntity;
import net.explorviz.landscape.proto.TelemetryEntity.EntityDescriptorCase;
import net.explorviz.landscape.repository.StaticStructureCache;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;
import org.neo4j.ogm.transaction.Transaction;

/** Receives runtime analysis data extracted from OpenTelemetry signals. */
@ApplicationScoped
public class TelemetryConsumer {

  @Inject DemoMode demoMode;

  @Inject SessionFactory sessionFactory;

  @Inject StaticStructureCache staticStructureCache;

  @Inject KnownTelemetryEntities knownEntities;

  private static final Map<EntityDescriptorCase, TelemetryHandler> DESCRIPTOR_TO_HANDLER =
      new EnumMap<>(EntityDescriptorCase.class);

  @Inject
  public TelemetryConsumer(
      final CodeTelemetryHandler codeHandler,
      final DatabaseTelemetryHandler dbHandler,
      final RpcServerTelemetryHandler rpcServerHandler,
      final RpcClientTelemetryHandler rpcClientHandler,
      final HttpServerTelemetryHandler httpServerHandler,
      final HttpClientTelemetryHandler httpClientHandler,
      final MessagingTelemetryHandler messagingHandler,
      final GenericTelemetryHandler genericHandler) {
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.CODE_DESCRIPTOR, codeHandler);
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.DATABASE_DESCRIPTOR, dbHandler);
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.RPC_SERVER_DESCRIPTOR, rpcServerHandler);
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.RPC_CLIENT_DESCRIPTOR, rpcClientHandler);
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.HTTP_SERVER_DESCRIPTOR, httpServerHandler);
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.HTTP_CLIENT_DESCRIPTOR, httpClientHandler);
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.MESSAGING_DESCRIPTOR, messagingHandler);
    DESCRIPTOR_TO_HANDLER.put(EntityDescriptorCase.GENERIC_ENTITY_DESCRIPTOR, genericHandler);
  }

  // Deliberately without a span: a span is telemetry, for which the collector sends an entity that
  // arrives here in turn. A span for every message would thus keep the topic busy forever. The
  // handlers have a span for the entities that are written.
  @Blocking
  @Incoming("telemetry-entities")
  public void consume(final byte[] bytes) {
    if (demoMode.isEnabled()) {
      return;
    }
    final TelemetryEntity entity;
    try {
      entity = TelemetryEntity.parseFrom(bytes);
    } catch (InvalidProtocolBufferException e) {
      Log.error("Invalid protocol buffer", e);
      return;
    }

    // Most messages repeat an entity that was written a moment ago: nothing to do for those.
    final ByteString entityBytes = ByteString.copyFrom(bytes);
    if (!knownEntities.rememberIfUnknown(entity.getLandscapeTokenId(), entityBytes)) {
      return;
    }

    final Session session = sessionFactory.openSession();
    // Whether the graph may be different afterwards, which is not known if writing fails.
    boolean changed = true;

    try (Transaction tx = session.beginTransaction()) {
      final TelemetryHandler handler = DESCRIPTOR_TO_HANDLER.get(entity.getEntityDescriptorCase());
      if (handler == null) {
        throw new IllegalStateException(
            "Unhandled entity descriptor type: " + entity.getEntityDescriptorCase());
      }
      final boolean written = handler.saveEntity(session, entity);
      tx.commit();
      changed = written;
    } catch (Exception e) {
      knownEntities.forget(entity.getLandscapeTokenId(), entityBytes);
      Log.error("Failed to process telemetry entity: " + entity, e);
    } finally {
      // Runtime data reaches into the static structure: it adds applications (cities) and sets
      // the telemetry keys of the files of a commit. An entity that is written again once it is
      // no longer remembered mostly leaves the graph as it is, though, and the kept responses
      // with it.
      if (changed) {
        staticStructureCache.invalidate(entity.getLandscapeTokenId());
      }
    }
  }
}
