package net.explorviz.landscape.messaging.telemetry;

import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;
import net.explorviz.landscape.messaging.telemetry.handler.CodeTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.DatabaseTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.GenericTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.HttpClientTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.HttpServerTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.MessagingTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.RpcClientTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.RpcServerTelemetryHandler;
import net.explorviz.landscape.messaging.telemetry.handler.TelemetryHandler;
import net.explorviz.landscape.proto.CodeDescriptor;
import net.explorviz.landscape.proto.DatabaseDescriptor;
import net.explorviz.landscape.proto.GenericEntityDescriptor;
import net.explorviz.landscape.proto.HttpClientDescriptor;
import net.explorviz.landscape.proto.HttpServerDescriptor;
import net.explorviz.landscape.proto.MessagingDescriptor;
import net.explorviz.landscape.proto.RpcClientDescriptor;
import net.explorviz.landscape.proto.RpcServerDescriptor;
import net.explorviz.landscape.proto.TelemetryEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

/**
 * Tests that the handlers tell whether an entity changed the graph, which decides whether the kept
 * static structure of its landscape is dropped.
 */
@QuarkusTest
class TelemetryHandlerChangeDetectionTest {

  private static final String TOKEN = "change-detection";
  private static final String COMMIT = "commit1";

  @Inject CodeTelemetryHandler codeHandler;
  @Inject DatabaseTelemetryHandler databaseHandler;
  @Inject RpcServerTelemetryHandler rpcServerHandler;
  @Inject RpcClientTelemetryHandler rpcClientHandler;
  @Inject HttpServerTelemetryHandler httpServerHandler;
  @Inject HttpClientTelemetryHandler httpClientHandler;
  @Inject MessagingTelemetryHandler messagingHandler;
  @Inject GenericTelemetryHandler genericHandler;

  @Inject SessionFactory sessionFactory;

  private Session session;

  private record Case(TelemetryHandler handler, TelemetryEntity entity) {}

  @BeforeEach
  void setUp() {
    session = sessionFactory.openSession();
    resetDatabase(session);
  }

  @Test
  void runtimeEntityChangesTheGraphOnlyOnce() {
    for (final Case testCase : cases(false)) {
      final String name = testCase.entity().getEntityDescriptorCase().name();
      assertTrue(testCase.handler().saveEntity(session, testCase.entity()), name);
      assertFalse(testCase.handler().saveEntity(session, testCase.entity()), name);
    }
  }

  @Test
  void entityOfCommitChangesTheGraphOnlyOnce() {
    session.query(
        """
        CREATE (:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Repository {name: "repo"})
          -[:CONTAINS]->(:Commit {hash: $commitHash})
        """,
        Map.of("tokenId", TOKEN, "commitHash", COMMIT));

    for (final Case testCase : cases(true)) {
      final String name = testCase.entity().getEntityDescriptorCase().name();
      assertTrue(testCase.handler().saveEntity(session, testCase.entity()), name);
      assertFalse(testCase.handler().saveEntity(session, testCase.entity()), name);
    }

    // Every entity but the function, whose file no analysis found, belongs to the commit.
    assertEquals(
        7L,
        session.queryForObject(
            Long.class,
            """
            MATCH (:Commit {hash: $commitHash})-[r:CONTAINS]->()
            RETURN count(r)
            """,
            Map.of("commitHash", COMMIT)));
  }

  @Test
  void telemetryKeyOfExistingStaticFileChangesTheGraphOnlyOnce() {
    session.query(
        """
        CREATE (l:Landscape {tokenId: $tokenId})-[:CONTAINS]->(:Repository {name: "repo"})
          -[:CONTAINS]->(commit:Commit {hash: $commitHash})
        CREATE (l)-[:CONTAINS]->(:Application {name: "app"})-[:HAS_ROOT]->(:Directory {name: "*"})
          -[:CONTAINS]->(:Directory {name: "src"})
          -[:CONTAINS]->(file:FileRevision {name: "Main.java"})
          -[:CONTAINS]->(:Clazz {name: "Main"})-[:CONTAINS]->(:Function {name: "main"})
        CREATE (commit)-[:CONTAINS]->(file)
        """,
        Map.of("tokenId", TOKEN, "commitHash", COMMIT));

    final TelemetryEntity entity = entity(true).setCodeDescriptor(codeDescriptor("key")).build();
    assertTrue(codeHandler.saveEntity(session, entity));
    assertFalse(codeHandler.saveEntity(session, entity));

    final TelemetryEntity otherKey =
        entity(true).setCodeDescriptor(codeDescriptor("other-key")).build();
    assertTrue(codeHandler.saveEntity(session, otherKey));
  }

  @Test
  void furtherHttpMethodChangesTheGraph() {
    final TelemetryEntity get = entity(false).setHttpServerDescriptor(endpoint("GET")).build();
    final TelemetryEntity post = entity(false).setHttpServerDescriptor(endpoint("POST")).build();

    assertTrue(httpServerHandler.saveEntity(session, get));
    assertTrue(httpServerHandler.saveEntity(session, post));
    assertFalse(httpServerHandler.saveEntity(session, get));
    assertFalse(httpServerHandler.saveEntity(session, post));
  }

  private List<Case> cases(final boolean withCommit) {
    return List.of(
        new Case(codeHandler, entity(withCommit).setCodeDescriptor(codeDescriptor("key")).build()),
        new Case(
            databaseHandler,
            entity(withCommit)
                .setDatabaseDescriptor(
                    DatabaseDescriptor.newBuilder()
                        .setSystemName("postgresql")
                        .setTelemetryKey("key")
                        .setDatabaseName("db")
                        .setTableName("table"))
                .build()),
        new Case(
            rpcServerHandler,
            entity(withCommit)
                .setRpcServerDescriptor(
                    RpcServerDescriptor.newBuilder()
                        .setApplicationName("app")
                        .setServiceTelemetryKey("service-key")
                        .setServiceName("net.explorviz.Service")
                        .setMethodTelemetryKey("method-key")
                        .setMethodName("call")
                        .setSystemName("grpc"))
                .build()),
        new Case(
            rpcClientHandler,
            entity(withCommit)
                .setRpcClientDescriptor(
                    RpcClientDescriptor.newBuilder()
                        .setApplicationName("app")
                        .setTelemetryKey("key")
                        .setSystemName("grpc"))
                .build()),
        new Case(
            httpServerHandler, entity(withCommit).setHttpServerDescriptor(endpoint("GET")).build()),
        new Case(
            httpClientHandler,
            entity(withCommit)
                .setHttpClientDescriptor(
                    HttpClientDescriptor.newBuilder()
                        .setApplicationName("app")
                        .setTelemetryKey("key"))
                .build()),
        new Case(
            messagingHandler,
            entity(withCommit)
                .setMessagingDescriptor(
                    MessagingDescriptor.newBuilder()
                        .setSystemName("kafka")
                        .setDestinationName("topic")
                        .setTelemetryKey("key"))
                .build()),
        new Case(
            genericHandler,
            entity(withCommit)
                .setGenericEntityDescriptor(
                    GenericEntityDescriptor.newBuilder()
                        .setServiceName("app")
                        .setName("entity")
                        .setTelemetryKey("key"))
                .build()));
  }

  private static TelemetryEntity.Builder entity(final boolean withCommit) {
    final TelemetryEntity.Builder builder =
        TelemetryEntity.newBuilder().setLandscapeTokenId(TOKEN).setInstrumentationScope("scope");
    if (withCommit) {
      builder.setGitCommitHash(COMMIT);
    }
    return builder;
  }

  private static CodeDescriptor.Builder codeDescriptor(final String telemetryKey) {
    return CodeDescriptor.newBuilder()
        .setApplicationName("app")
        .setFileTelemetryKey("file-" + telemetryKey)
        .setFilePath("src/Main.java")
        .setFunctionTelemetryKey("function-" + telemetryKey)
        .setFunctionName("main")
        .setClassName("Main")
        .setLanguage("java");
  }

  private static HttpServerDescriptor.Builder endpoint(final String method) {
    return HttpServerDescriptor.newBuilder()
        .setApplicationName("app")
        .setTelemetryKey("key")
        .setRoute("/users/{id}")
        .setMethod(method);
  }
}
