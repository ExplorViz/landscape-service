package net.explorviz.landscape.api.v3;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.StaticDependencyDto;
import net.explorviz.landscape.api.v3.model.StaticDependencyType;
import net.explorviz.landscape.repository.StaticDependencyRepository;
import org.jboss.resteasy.reactive.RestPath;
import org.jboss.resteasy.reactive.RestQuery;
import org.neo4j.ogm.session.SessionFactory;

/**
 * Static code dependencies (imports, inheritance, calls, type usages) between files of a commit.
 */
@Path("/v3/landscapes/{landscapeToken}/staticDependencies")
@Produces(MediaType.APPLICATION_JSON)
public class StaticDependencyResource {

  @Inject SessionFactory sessionFactory;
  @Inject StaticDependencyRepository staticDependencyRepository;

  /**
   * The static dependencies of all given types, e.g. {@code ?type=IMPORT&type=CALLS}, so that
   * several types can be shown together. Each dependency carries its type.
   */
  @GET
  public List<StaticDependencyDto> getDependencies(
      @RestPath final String landscapeToken,
      @RestQuery final String commitHash,
      @RestQuery final String repositoryName,
      @RestQuery("type") final List<StaticDependencyType> types) {
    final List<StaticDependencyDto> dependencies = new ArrayList<>();
    for (final StaticDependencyType type : distinctTypes(types)) {
      dependencies.addAll(fetch(landscapeToken, repositoryName, commitHash, type));
    }
    return dependencies;
  }

  /**
   * The static dependencies of all given types of two compared commits, each with whether it was
   * added in the second commit, removed from the first, changed or left unchanged. Their ends are
   * the buildings of the comparison landscape of the two commits.
   */
  @GET
  @Path("/comparison")
  public List<StaticDependencyDto> compareDependencies(
      @RestPath final String landscapeToken,
      @RestQuery final String firstCommitHash,
      @RestQuery final String secondCommitHash,
      @RestQuery final String repositoryName,
      @RestQuery("type") final List<StaticDependencyType> types) {
    requireCommitHash("firstCommitHash", firstCommitHash);
    requireCommitHash("secondCommitHash", secondCommitHash);
    final List<StaticDependencyDto> dependencies = new ArrayList<>();
    for (final StaticDependencyType type : distinctTypes(types)) {
      dependencies.addAll(
          staticDependencyRepository.compareDependencies(
              sessionFactory.openSession(),
              landscapeToken,
              repositoryOrAll(repositoryName),
              firstCommitHash,
              secondCommitHash,
              type));
    }
    return dependencies;
  }

  private static Set<StaticDependencyType> distinctTypes(final List<StaticDependencyType> types) {
    if (types == null || types.isEmpty()) {
      throw new BadRequestException("Query parameter type is required");
    }
    return new LinkedHashSet<>(types);
  }

  private static void requireCommitHash(final String name, final String commitHash) {
    if (commitHash == null || commitHash.isBlank()) {
      throw new BadRequestException("Query parameter " + name + " is required");
    }
  }

  /** {@code null}, i.e. all repositories of the landscape, without a repository name. */
  private static String repositoryOrAll(final String repositoryName) {
    return repositoryName == null || repositoryName.isBlank() ? null : repositoryName;
  }

  @GET
  @Path("/imports")
  public List<StaticDependencyDto> getImportDependencies(
      @RestPath final String landscapeToken,
      @RestQuery final String commitHash,
      @RestQuery final String repositoryName) {
    return fetch(landscapeToken, repositoryName, commitHash, StaticDependencyType.IMPORT);
  }

  @GET
  @Path("/extends")
  public List<StaticDependencyDto> getExtendsDependencies(
      @RestPath final String landscapeToken,
      @RestQuery final String commitHash,
      @RestQuery final String repositoryName) {
    return fetch(landscapeToken, repositoryName, commitHash, StaticDependencyType.EXTENDS);
  }

  @GET
  @Path("/implements")
  public List<StaticDependencyDto> getImplementsDependencies(
      @RestPath final String landscapeToken,
      @RestQuery final String commitHash,
      @RestQuery final String repositoryName) {
    return fetch(landscapeToken, repositoryName, commitHash, StaticDependencyType.IMPLEMENTS);
  }

  @GET
  @Path("/methodCalls")
  public List<StaticDependencyDto> getMethodCallDependencies(
      @RestPath final String landscapeToken,
      @RestQuery final String commitHash,
      @RestQuery final String repositoryName) {
    return fetch(landscapeToken, repositoryName, commitHash, StaticDependencyType.CALLS);
  }

  @GET
  @Path("/fieldTypeUsages")
  public List<StaticDependencyDto> getFieldTypeUsageDependencies(
      @RestPath final String landscapeToken,
      @RestQuery final String commitHash,
      @RestQuery final String repositoryName) {
    return fetch(landscapeToken, repositoryName, commitHash, StaticDependencyType.USES_TYPE);
  }

  private List<StaticDependencyDto> fetch(
      final String landscapeToken,
      final String repositoryName,
      final String commitHash,
      final StaticDependencyType type) {
    requireCommitHash("commitHash", commitHash);
    return staticDependencyRepository.fetchDependencies(
        sessionFactory.openSession(),
        landscapeToken,
        repositoryOrAll(repositoryName),
        commitHash,
        type);
  }
}
