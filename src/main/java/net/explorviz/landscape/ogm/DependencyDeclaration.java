package net.explorviz.landscape.ogm;

import java.util.Comparator;
import org.neo4j.ogm.annotation.EndNode;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.RelationshipEntity;
import org.neo4j.ogm.annotation.StartNode;

/**
 * The {@code DECLARES} edge from a dependency manifest to a {@link Dependency} it declares. Holds
 * what describes the declaration in the file rather than the package itself.
 */
@RelationshipEntity(type = "DECLARES")
public class DependencyDeclaration implements Comparable<DependencyDeclaration> {

  private static final Comparator<DependencyDeclaration> ORDER =
      Comparator.comparingInt(DependencyDeclaration::getLine)
          .thenComparing(
              declaration -> declaration.getDependency().getName(),
              Comparator.nullsFirst(Comparator.naturalOrder()));

  @Id @GeneratedValue private Long id;

  @StartNode private FileRevision fileRevision;

  @EndNode private Dependency dependency;

  /** Line in the manifest where the declaration starts. */
  private int line;

  public DependencyDeclaration() {
    // Empty constructor required by Neo4j OGM
  }

  public Long getId() {
    return id;
  }

  public FileRevision getFileRevision() {
    return fileRevision;
  }

  public Dependency getDependency() {
    return dependency;
  }

  public int getLine() {
    return line;
  }

  @Override
  public int compareTo(final DependencyDeclaration other) {
    return ORDER.compare(this, other);
  }

  @Override
  public boolean equals(final Object other) {
    if (this == other) {
      return true;
    }
    if (!(other instanceof final DependencyDeclaration otherDeclaration)) {
      return false;
    }
    return id != null && id.equals(otherDeclaration.id);
  }

  @Override
  public int hashCode() {
    return id != null ? id.hashCode() : System.identityHashCode(this);
  }
}
