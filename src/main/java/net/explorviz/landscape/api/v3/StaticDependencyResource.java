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
    if (types == null || types.isEmpty()) {
      throw new BadRequestException("Query parameter type is required");
    }
    final List<StaticDependencyDto> dependencies = new ArrayList<>();
    for (final StaticDependencyType type : new LinkedHashSet<>(types)) {
      dependencies.addAll(fetch(landscapeToken, repositoryName, commitHash, type));
    }
    return dependencies;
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
    if (commitHash == null || commitHash.isBlank()) {
      throw new BadRequestException("Query parameter commitHash is required");
    }
    final String repo = repositoryName == null || repositoryName.isBlank() ? null : repositoryName;
    return staticDependencyRepository.fetchDependencies(
        sessionFactory.openSession(), landscapeToken, repo, commitHash, type);
  }
}
