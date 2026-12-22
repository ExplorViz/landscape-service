package net.explorviz.landscape.ogm;

import java.util.List;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;

/**
 * A package declared in a dependency manifest such as {@code requirements.txt}. Each {@link
 * FileRevision} of the manifest has its own dependency nodes, like it has its own functions. Where
 * the file declares them is stored on the edge, see {@link DependencyDeclaration}.
 */
@NodeEntity
public class Dependency {

  @Id @GeneratedValue private Long id;

  /** Normalized package name, e.g. {@code langchain-openai}. */
  private String name;

  /** Version specifier without whitespace, e.g. {@code >=0.2,<0.3}; empty if not pinned. */
  private String versionSpecifier;

  /** Whether the package was classified as an AI library. */
  private boolean isAi;

  /** Display name of the library, e.g. {@code LangChain}; null if the library is not known. */
  private String library;

  /** AI categories of the library, e.g. {@code LLM_FRAMEWORK}; null if not an AI library. */
  private List<String> aiCategories;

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

  public boolean isAi() {
    return isAi;
  }

  public String getLibrary() {
    return library;
  }

  public List<String> getAiCategories() {
    return aiCategories == null ? List.of() : List.copyOf(aiCategories);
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
