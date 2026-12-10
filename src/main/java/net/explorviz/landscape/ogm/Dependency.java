package net.explorviz.landscape.ogm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;

/**
 * A package declared in a dependency manifest such as {@code requirements.txt}. Each {@link
 * FileRevision} of the manifest contains its own dependencies, like it contains its own functions.
 */
@NodeEntity
public class Dependency implements Comparable<Dependency> {

  private static final Comparator<Dependency> ORDER =
      Comparator.comparingInt(Dependency::getLine)
          .thenComparing(Dependency::getName, Comparator.nullsFirst(Comparator.naturalOrder()));

  @Id @GeneratedValue private Long id;

  /** Normalized package name, e.g. {@code langchain-openai}. */
  private String name;

  /** Version specifier without whitespace, e.g. {@code >=0.2,<0.3}; empty if not pinned. */
  private String versionSpecifier;

  private final List<String> extras = new ArrayList<>();

  /** Environment marker, e.g. {@code python_version < "3.11"}; empty if none. */
  private String marker;

  /** Line in the manifest where the declaration starts. */
  private int line;

  /** Display name of the AI library, e.g. {@code LangChain}; null if not an AI library. */
  private String aiLibrary;

  /** Category of the AI library, e.g. {@code LLM_FRAMEWORK}; null if not an AI library. */
  private String aiCategory;

  public Dependency() {
    // Empty constructor required by Neo4j OGM
  }

  public Long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getVersionSpecifier() {
    return versionSpecifier;
  }

  public List<String> getExtras() {
    return List.copyOf(extras);
  }

  public String getMarker() {
    return marker;
  }

  public int getLine() {
    return line;
  }

  public String getAiLibrary() {
    return aiLibrary;
  }

  public String getAiCategory() {
    return aiCategory;
  }

  @Override
  public int compareTo(final Dependency other) {
    return ORDER.compare(this, other);
  }

  @Override
  public boolean equals(final Object other) {
    if (this == other) {
      return true;
    }
    if (!(other instanceof final Dependency otherDependency)) {
      return false;
    }
    return id != null && id.equals(otherDependency.id);
  }

  @Override
  public int hashCode() {
    return id != null ? id.hashCode() : System.identityHashCode(this);
  }
}
