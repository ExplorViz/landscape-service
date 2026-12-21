package net.explorviz.landscape.repository;

import static net.explorviz.landscape.util.TestUtils.resetDatabase;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

@QuarkusTest
class DirectoryMergeDependenciesTest {

  @Inject SessionFactory sessionFactory;

  @Inject DirectoryRepository directoryRepository;

  @Test
  void movedFilesKeepTheirDependencies() {
    final Session session = sessionFactory.openSession();
    resetDatabase(session);
    final Map<String, Object> ids =
        session
            .query(
                """
                CREATE (src:Directory {name: 'src'}), (dst:Directory {name: 'dst'})
                CREATE (src)-[:CONTAINS]->(:FileRevision {name: 'requirements-dev.txt', hash: 'dev'})
                  -[:DECLARES {line: 1}]->(:Dependency {name: 'moved'})
                CREATE (dst)-[:CONTAINS]->(:FileRevision {name: 'requirements.txt', hash: 'same'})
                  -[:DECLARES {line: 1}]->(:Dependency {name: 'existing'})
                RETURN id(src) AS src, id(dst) AS dst
                """,
                Map.of())
            .queryResults()
            .iterator()
            .next();

    directoryRepository.mergeDirectories(session, (Long) ids.get("src"), (Long) ids.get("dst"));

    final Iterable<String> remaining =
        session.query(String.class, "MATCH (d:Dependency) RETURN d.name ORDER BY d.name", Map.of());
    assertEquals(
        List.of("existing", "moved"),
        StreamSupport.stream(remaining.spliterator(), false).toList());
  }
}
