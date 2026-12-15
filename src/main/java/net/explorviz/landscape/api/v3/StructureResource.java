package net.explorviz.landscape.api.v3;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.explorviz.landscape.api.v3.model.CityRenameRequest;
import net.explorviz.landscape.api.v3.model.CommitComparison;
import net.explorviz.landscape.api.v3.model.EvolutionStructureBatchRequest;
import net.explorviz.landscape.api.v3.model.FileDetailedDto;
import net.explorviz.landscape.api.v3.model.RepositoryEvolutionSelectionDto;
import net.explorviz.landscape.api.v3.model.landscape.AnimationSkeletonDto;
import net.explorviz.landscape.api.v3.model.landscape.AnimationWindowDeltaDto;
import net.explorviz.landscape.api.v3.model.landscape.AnimationWindowDto;
import net.explorviz.landscape.api.v3.model.landscape.FileHistoryDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.repository.FileDetailedMapper;
import net.explorviz.landscape.repository.FileHistoryRepository;
import net.explorviz.landscape.repository.FileRevisionRepository;
import net.explorviz.landscape.repository.StaticStructureCache;
import net.explorviz.landscape.repository.StructureRepository;
import org.jboss.resteasy.reactive.RestPath;
import org.jboss.resteasy.reactive.RestQuery;
import org.neo4j.ogm.session.Session;
import org.neo4j.ogm.session.SessionFactory;

/** Contains endpoints concerning landscape structure data, i.e. the shape of the landscape. */
@Path("/v3/landscapes/{landscapeToken}/structure")
public class StructureResource {

  @Inject SessionFactory sessionFactory;

  @Inject StructureRepository structureRepository;
  @Inject FileDetailedMapper fileDetailedMapper;
  @Inject FileRevisionRepository fileRevisionRepository;
  @Inject FileHistoryRepository fileHistoryRepository;
  @Inject StaticStructureCache staticStructureCache;
  @Inject ObjectMapper objectMapper;

  /** Check whether the landscape has runtime or repository analysis data. */
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/has-data")
  public boolean hasData(@RestPath final String landscapeToken) {
    return structureRepository.hasData(sessionFactory.openSession(), landscapeToken);
  }

  /** Retrieve all structure data gathered from runtime analysis. */
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/runtime")
  public FlatLandscapeDto getRuntimeStructureData(@RestPath final String landscapeToken) {
    final Session session = sessionFactory.openSession();

    return structureRepository.fetchFlatLandscapeForRuntimeData(session, landscapeToken);
  }

  /**
   * Renames a city (Application or DatabaseSystem) by setting its user-facing display name in
   * Neo4j. The identity {@code name} used by telemetry MERGE is left unchanged.
   */
  @PATCH
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/cities/{cityId}")
  public Response renameCity(
      @RestPath final String landscapeToken,
      @RestPath final String cityId,
      final CityRenameRequest request) {
    if (request == null || request.name() == null || request.name().isBlank()) {
      throw new BadRequestException("City name must be non-blank");
    }

    final long neo4jId;
    try {
      neo4jId = Long.parseLong(cityId);
    } catch (final NumberFormatException e) {
      throw new BadRequestException("City id must be a numeric Neo4j node id", e);
    }

    final Session session = sessionFactory.openSession();
    final String effectiveName =
        structureRepository.renameCity(session, landscapeToken, neo4jId, request.name().trim());

    if (effectiveName == null) {
      throw new NotFoundException("City not found in landscape");
    }
    // The static structure of every commit names the city.
    staticStructureCache.invalidate(landscapeToken);

    return Response.ok(Map.of("id", cityId, "name", effectiveName)).build();
  }

  /**
   * Retrieve structure data gathered from static analysis for a particular application and commit.
   *
   * @param landscapeToken String identifier of the landscape
   * @param repositoryName Name of the repository for which to retrieve structure data
   * @param commitHash Identifier of the git commit for which to retrieve structure
   * @return The flat landscape containing the applications of the repository at the given commit,
   *     where each application represents a city
   */
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/{repositoryName}/{commitHash}")
  public Response getStaticStructureData(
      @RestPath final String landscapeToken,
      @RestPath final String repositoryName,
      @RestPath final String commitHash,
      @Context final HttpHeaders headers) {
    return staticStructureResponse(
        landscapeToken,
        List.of(new RepositoryEvolutionSelectionDto(repositoryName, List.of(commitHash))),
        headers,
        () ->
            structureRepository.fetchFlatLandscapeForStaticData(
                sessionFactory.openSession(),
                new StructureRepository.StaticDataRequest(
                    landscapeToken, repositoryName, commitHash)));
  }

  /**
   * Retrieve union of structure data for the two provided commits within the given repository. The
   * {@link CommitComparison} value is set relative to the second commit, e.g. "DELETED" is written
   * if some component is present in the first commit, but not the second.
   *
   * @param landscapeToken String identifier of the landscape
   * @param repositoryName Name of the repository for which to retrieve structure data
   * @param firstCommitHash Identifier of the first git commit against which to compare the second
   * @param secondCommitHash Identifier of the second git commit for which to retrieve structure.
   *     All {@link CommitComparison} values are given relative to this commit
   * @return A flat landscape containing the union of the applications in the specified repository
   */
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/{repositoryName}/{firstCommitHash}-{secondCommitHash}")
  public Response getCombinedStaticStructureData(
      @RestPath final String landscapeToken,
      @RestPath final String repositoryName,
      @RestPath final String firstCommitHash,
      @RestPath final String secondCommitHash,
      @Context final HttpHeaders headers) {
    return staticStructureResponse(
        landscapeToken,
        List.of(
            new RepositoryEvolutionSelectionDto(
                repositoryName, List.of(firstCommitHash, secondCommitHash))),
        headers,
        () ->
            structureRepository.fetchCombinedFlatLandscape(
                sessionFactory.openSession(),
                new StructureRepository.CombinedStaticDataRequest(
                    landscapeToken, repositoryName, firstCommitHash, secondCommitHash)));
  }

  /**
   * Retrieves static structure for multiple repositories in one request. Each list entry names a
   * repository and supplies either one commit hash or two hashes (baseline then target, identical
   * to {@link #getCombinedStaticStructureData}). Results are merged into a single flat landscape.
   */
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/batch")
  public Response postEvolutionStructureBatch(
      @RestPath final String landscapeToken,
      final EvolutionStructureBatchRequest request,
      @Context final HttpHeaders headers) {

    final List<RepositoryEvolutionSelectionDto> repositories =
        EvolutionStructureBatchValidator.validatedSelections(request).stream()
            .map(
                selection ->
                    new RepositoryEvolutionSelectionDto(
                        selection.repositoryName(), List.copyOf(selection.commitHashes())))
            .toList();

    return staticStructureResponse(
        landscapeToken,
        repositories,
        headers,
        () ->
            structureRepository.fetchFlatLandscapeForEvolutionBatch(
                sessionFactory.openSession(), landscapeToken, repositories));
  }

  /**
   * The static structure of the selected commits as a JSON response, taken from the {@link
   * StaticStructureCache} if the landscape did not change since the same commits were last asked
   * for. The response is kept compressed, which is how nearly every client wants it, and takes a
   * small part of the memory.
   *
   * @param selections The selected commits, which identify the response within the landscape
   * @param loader Reads the structure of the selected commits from the database
   */
  private Response staticStructureResponse(
      final String landscapeToken,
      final List<RepositoryEvolutionSelectionDto> selections,
      final HttpHeaders headers,
      final Supplier<FlatLandscapeDto> loader) {

    final byte[] gzippedJson =
        staticStructureCache.get(landscapeToken, selections, () -> gzippedJson(loader.get()));

    final Response.ResponseBuilder response =
        Response.ok().type(MediaType.APPLICATION_JSON).header(HttpHeaders.VARY, "Accept-Encoding");

    if (acceptsGzip(headers)) {
      return response.entity(gzippedJson).header(HttpHeaders.CONTENT_ENCODING, "gzip").build();
    }

    final StreamingOutput json =
        output -> {
          try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(gzippedJson))) {
            input.transferTo(output);
          }
        };
    return response.entity(json).build();
  }

  private byte[] gzippedJson(final FlatLandscapeDto landscape) {
    final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
      objectMapper.writeValue(gzip, landscape);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return bytes.toByteArray();
  }

  private static boolean acceptsGzip(final HttpHeaders headers) {
    final String acceptEncoding = headers.getHeaderString(HttpHeaders.ACCEPT_ENCODING);
    if (acceptEncoding == null) {
      return false;
    }
    for (final String coding : acceptEncoding.toLowerCase(Locale.ROOT).split(",")) {
      final String[] parts = coding.trim().split(";");
      final String name = parts[0].trim();
      final boolean refused = parts.length > 1 && parts[1].replace(" ", "").matches("q=0(\\.0*)?");
      if (("gzip".equals(name) || "*".equals(name)) && !refused) {
        return true;
      }
    }
    return false;
  }

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/file-revision/{id}")
  public FileDetailedDto getFileDetailsById(
      @RestPath final String landscapeToken,
      @RestPath final Long id,
      @QueryParam("commitHash") final String commitHash) {
    final Session session = sessionFactory.openSession();

    return fileRevisionRepository
        .findFileDetailedContext(session, landscapeToken, id)
        .map(context -> fileDetailedMapper.map(context, commitHash))
        .orElseThrow(() -> new NotFoundException("File revision not found"));
  }

  /**
   * Retrieve structure data gathered from static analysis for a particular application and commit.
   *
   * @param landscapeToken String identifier of the landscape
   * @param repositoryName Name of the repository for which to retrieve structure data
   * @return The flat landscape containing the applications of the repository at the given commit,
   *     where each application represents a city
   */
  /*
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/{repositoryName}/animation")
  public List<AnimationFrameDto> getEvolutionAnimation(
      @RestPath final String landscapeToken, @RestPath final String repositoryName) {
    final Session session = sessionFactory.openSession();

    return structureRepository.fetchFlatLandscapeForAnimation(
        session, landscapeToken, repositoryName);
        }*/
  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/{repositoryName}/animation")
  public AnimationWindowDto getEvolutionAnimation(
      @RestPath final String landscapeToken,
      @RestPath final String repositoryName,
      @RestQuery final String branch,
      @RestQuery @DefaultValue("0") final int start,
      @RestQuery @DefaultValue("-1") final int count,
      @RestQuery @DefaultValue("1") final int granularity,
      @RestQuery @DefaultValue("commit") final String groupBy,
      @RestQuery @DefaultValue("86400000") final long bucketSize) {
    final Session session = sessionFactory.openSession();
    return structureRepository.fetchAnimationWindow(
        session,
        landscapeToken,
        repositoryName,
        branch,
        start,
        count,
        granularity,
        groupBy,
        bucketSize);
  }

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/{repositoryName}/animation/delta")
  public AnimationWindowDeltaDto getEvolutionAnimationDelta(
      @RestPath final String landscapeToken,
      @RestPath final String repositoryName,
      @RestQuery final String branch,
      @RestQuery @DefaultValue("0") final int start,
      @RestQuery @DefaultValue("-1") final int count,
      @RestQuery @DefaultValue("1") final int granularity,
      @RestQuery @DefaultValue("commit") final String groupBy,
      @RestQuery @DefaultValue("86400000") final long bucketSize,
      @RestQuery @DefaultValue("1") final long agingWindow,
      @RestQuery @DefaultValue("0") final long rangeFrom,
      @RestQuery @DefaultValue("0") final long rangeTo) {
    final Session session = sessionFactory.openSession();
    return structureRepository.fetchAnimationDeltaWindow(
        session,
        landscapeToken,
        repositoryName,
        branch,
        start,
        count,
        granularity,
        groupBy,
        bucketSize,
        agingWindow,
        rangeFrom,
        rangeTo);
  }

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/{repositoryName}/animation/skeleton")
  public AnimationSkeletonDto getEvolutionAnimationSkeleton(
      @RestPath final String landscapeToken,
      @RestPath final String repositoryName,
      @RestQuery final String branch,
      @RestQuery @DefaultValue("0") final long rangeFrom,
      @RestQuery @DefaultValue("0") final long rangeTo) {
    final Session session = sessionFactory.openSession();
    return structureRepository.fetchAnimationSkeleton(
        session, landscapeToken, repositoryName, branch, rangeFrom, rangeTo);
  }

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Path("/evolution/{repositoryName}/file-history/{fileRevisionId}")
  public List<FileHistoryDto> getFileHistory(
      @RestPath final String landscapeToken,
      @RestPath final String repositoryName,
      @RestPath final long fileRevisionId) {
    final Session session = sessionFactory.openSession();
    return fileHistoryRepository.fetchFileHistory(session, fileRevisionId);
  }
}
