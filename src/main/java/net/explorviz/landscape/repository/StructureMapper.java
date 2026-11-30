package net.explorviz.landscape.repository;

import io.quarkus.logging.Log;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.explorviz.landscape.api.v3.model.MetricValue;
import net.explorviz.landscape.api.v3.model.TypeOfAnalysis;
import net.explorviz.landscape.api.v3.model.landscape.BuildingDto;
import net.explorviz.landscape.api.v3.model.landscape.CityDto;
import net.explorviz.landscape.api.v3.model.landscape.DistrictDto;
import net.explorviz.landscape.api.v3.model.landscape.FlatBaseModel;
import net.explorviz.landscape.api.v3.model.landscape.FlatLandscapeDto;
import net.explorviz.landscape.api.v3.model.landscape.ModelType;
import org.neo4j.ogm.model.Result;

/** Static mapper class for converting Neo4j results into FlatLandscapeDto. */
public final class StructureMapper {

  private static final String LABEL_APPLICATION = "Application";
  private static final String LABEL_SCOPE = "Scope";

  private static final String LABEL_DIRECTORY = "Directory";
  private static final String LABEL_FILE_REVISION = "FileRevision";

  private static final String LABEL_DATABASE_SYSTEM = "DatabaseSystem";

  private static final String LABEL_RPC_SYSTEM = "RPCSystem";
  private static final String LABEL_RPC_NAMESPACE = "RPCNamespace";
  private static final String LABEL_RPC_SERVICE = "RPCService";
  private static final String LABEL_RPC_CLIENT = "RPCClient";

  private static final String LABEL_HTTP_ENDPOINT = "HTTPEndpoint";
  private static final String LABEL_HTTP_CLIENT = "HTTPClient";

  private static final String LABEL_MESSAGING_DESTINATION = "MessagingDestination";

  private static final String LABEL_GENERIC_ENTITY = "GenericTelemetryEntity";

  private static final String LABEL_GENERIC_CITY = "GenericCity";
  private static final String LABEL_GENERIC_DISTRICT = "GenericDistrict";
  private static final String LABEL_GENERIC_BUILDING = "GenericBuilding";

  private static final Set<String> CITY_LABELS =
      Set.of(LABEL_APPLICATION, LABEL_DATABASE_SYSTEM, LABEL_GENERIC_CITY);

  private static final Set<String> DISTRICT_LABELS =
      Set.of(
          LABEL_SCOPE,
          LABEL_DIRECTORY,
          LABEL_RPC_SYSTEM,
          LABEL_RPC_NAMESPACE,
          LABEL_GENERIC_DISTRICT);

  private static final Set<String> BUILDING_LABELS =
      Set.of(
          LABEL_FILE_REVISION,
          LABEL_RPC_SERVICE,
          LABEL_RPC_CLIENT,
          LABEL_HTTP_ENDPOINT,
          LABEL_HTTP_CLIENT,
          LABEL_MESSAGING_DESTINATION,
          LABEL_GENERIC_ENTITY,
          LABEL_GENERIC_BUILDING);

  private static final Map<String, ModelType> LABEL_TO_TYPE =
      Map.ofEntries(
          Map.entry(LABEL_APPLICATION, ModelType.SERVICE),
          Map.entry(LABEL_SCOPE, ModelType.INSTRUMENTATION_SCOPE),
          Map.entry(LABEL_DIRECTORY, ModelType.CODE),
          Map.entry(LABEL_FILE_REVISION, ModelType.CODE),
          Map.entry(LABEL_DATABASE_SYSTEM, ModelType.DATABASE),
          Map.entry(LABEL_RPC_SYSTEM, ModelType.RPC),
          Map.entry(LABEL_RPC_NAMESPACE, ModelType.RPC),
          Map.entry(LABEL_RPC_SERVICE, ModelType.RPC),
          Map.entry(LABEL_RPC_CLIENT, ModelType.RPC),
          Map.entry(LABEL_HTTP_ENDPOINT, ModelType.HTTP),
          Map.entry(LABEL_HTTP_CLIENT, ModelType.HTTP),
          Map.entry(LABEL_MESSAGING_DESTINATION, ModelType.MESSAGING),
          Map.entry(LABEL_GENERIC_ENTITY, ModelType.UNKNOWN),
          Map.entry(LABEL_GENERIC_CITY, ModelType.GENERIC),
          Map.entry(LABEL_GENERIC_DISTRICT, ModelType.GENERIC),
          Map.entry(LABEL_GENERIC_BUILDING, ModelType.GENERIC));

  public record NodeData(
      Long id,
      Set<String> labels,
      Map<String, Object> properties,
      String name,
      String fqn,
      Long cityId,
      List<Long> childrenIds,
      Long parentId) {

    private static NodeData fromRow(final Map<String, Object> row) {
      final Long id = (Long) row.get("id");
      final Set<String> labels = Set.of((String[]) row.get("labels"));

      @SuppressWarnings("unchecked")
      final Map<String, Object> properties = (Map<String, Object>) row.get("properties");

      // Prefer user-assigned displayName over the identity name used by telemetry MERGE keys.
      final String fallbackName = (String) row.get("name");
      final Object displayName = properties != null ? properties.get("displayName") : null;
      final String name =
          displayName instanceof String value && !value.isBlank() ? value : fallbackName;
      final String fqn = (String) row.get("fqn");
      final Long cityId = (Long) row.get("cityId");

      // Queries that do not project children leave this null, so that they can be derived from
      // the parent references of the remaining rows instead.
      final List<Long> childrenIds =
          row.containsKey("childrenIds")
              ? (row.get("childrenIds") instanceof Long[] arr ? List.of(arr) : List.of())
              : null;

      final Long parentId = (Long) row.get("parentId");

      return new NodeData(id, labels, properties, name, fqn, cityId, childrenIds, parentId);
    }
  }

  private record ChildIds(List<String> districts, List<String> buildings) {}

  private StructureMapper() {}

  public static FlatLandscapeDto buildFlatLandscape(
      final String landscapeToken, final Result queryResult, final TypeOfAnalysis origin) {

    final Map<Long, NodeData> nodesById = new HashMap<>();

    queryResult.forEach(
        row -> {
          final NodeData data = NodeData.fromRow(row);
          nodesById.put(data.id, data);
        });

    return buildFlatLandscape(landscapeToken, nodesById, origin);
  }

  private static FlatLandscapeDto buildFlatLandscape(
      final String landscapeToken,
      final Map<Long, NodeData> nodesById,
      final TypeOfAnalysis origin) {

    final Map<Long, List<Long>> derivedChildIds = deriveChildIds(nodesById);
    final Map<String, List<String>> appIdToAllDistrictIds = new HashMap<>();
    final Map<String, List<String>> appIdToAllBuildingIds = new HashMap<>();

    final FlatLandscapeDto landscape = FlatLandscapeDto.newEmptyLandscape(landscapeToken);

    for (final NodeData data : nodesById.values()) {
      final String id = String.valueOf(data.id);
      final String cityId = String.valueOf(data.cityId);
      final String name = data.name;
      final String fqn = data.fqn;
      final String telemetryKey = (String) data.properties.get("telemetryKey");
      final ModelType type = getModelType(data);

      final FlatBaseModel model =
          new FlatBaseModel(id, name, fqn, telemetryKey, type, origin, null);

      final ChildIds childIds = getChildIds(nodesById, data, derivedChildIds);

      final NodeData parent = nodesById.get(data.parentId);
      final String parentDistrictId =
          parent != null && isDistrict(parent) ? String.valueOf(parent.id) : null;

      if (isCity(data)) {
        final List<String> allDistrictIds =
            appIdToAllDistrictIds.computeIfAbsent(id, k -> new ArrayList<>());
        final List<String> allBuildingIds =
            appIdToAllBuildingIds.computeIfAbsent(id, k -> new ArrayList<>());
        landscape
            .cities()
            .put(
                id,
                new CityDto(
                    model, childIds.districts, childIds.buildings, allDistrictIds, allBuildingIds));
      } else if (isDistrict(data)) {
        landscape
            .districts()
            .put(
                id,
                new DistrictDto(
                    model, cityId, parentDistrictId, childIds.districts, childIds.buildings));
        appIdToAllDistrictIds.computeIfAbsent(cityId, k -> new ArrayList<>()).add(id);
      } else if (isBuilding(data)) {
        landscape
            .buildings()
            .put(
                id,
                new BuildingDto(
                    model,
                    cityId,
                    parentDistrictId,
                    (String) data.properties.get("language"),
                    extractMetrics(data.properties),
                    (String) data.properties.get("hash")));
        appIdToAllBuildingIds.computeIfAbsent(cityId, k -> new ArrayList<>()).add(id);
      }
    }

    return landscape;
  }

  /**
   * Splits a result set that covers several independent landscapes into one {@link
   * FlatLandscapeDto} per {@code resultKey} column value. Used to serve a batch of (repository,
   * commit) pairs from a single query.
   */
  static Map<String, FlatLandscapeDto> buildFlatLandscapesByKey(
      final String landscapeToken, final Result queryResult, final TypeOfAnalysis origin) {

    final Map<String, Map<Long, NodeData>> nodesByKey = new HashMap<>();

    queryResult.forEach(
        row -> {
          final NodeData data = NodeData.fromRow(row);
          nodesByKey
              .computeIfAbsent((String) row.get("resultKey"), key -> new HashMap<>())
              .put(data.id, data);
        });

    final Map<String, FlatLandscapeDto> landscapes = new HashMap<>();
    nodesByKey.forEach(
        (key, nodesById) ->
            landscapes.put(key, buildFlatLandscape(landscapeToken, nodesById, origin)));
    return landscapes;
  }

  /** Inverts the parent references of the result set into a parent to children lookup. */
  private static Map<Long, List<Long>> deriveChildIds(final Map<Long, NodeData> nodesById) {
    final Map<Long, List<Long>> childIdsByParentId = new HashMap<>();
    for (final NodeData data : nodesById.values()) {
      if (data.parentId != null) {
        childIdsByParentId.computeIfAbsent(data.parentId, k -> new ArrayList<>()).add(data.id);
      }
    }
    return childIdsByParentId;
  }

  private static ChildIds getChildIds(
      final Map<Long, NodeData> nodesById,
      final NodeData data,
      final Map<Long, List<Long>> derivedChildIds) {

    final List<Long> childrenIds =
        data.childrenIds == null
            ? derivedChildIds.getOrDefault(data.id, List.of())
            : data.childrenIds;

    final ChildIds childIds = new ChildIds(new ArrayList<>(), new ArrayList<>());
    for (final Long childId : childrenIds) {
      final NodeData child = nodesById.get(childId);
      final String childIdStr = String.valueOf(childId);

      if (child == null) {
        Log.warnf("Ignoring child node missing from the result set: %d", childId);
      } else if (isDistrict(child)) {
        childIds.districts.add(childIdStr);
      } else if (isBuilding(child)) {
        childIds.buildings.add(childIdStr);
      } else {
        Log.warnf("Ignoring unhandled child node type: %s", child);
      }
    }
    return childIds;
  }

  private static boolean isCity(final NodeData node) {
    for (final String label : node.labels) {
      if (CITY_LABELS.contains(label)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isDistrict(final NodeData node) {
    for (final String label : node.labels) {
      if (DISTRICT_LABELS.contains(label)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isBuilding(final NodeData node) {
    for (final String label : node.labels) {
      if (BUILDING_LABELS.contains(label)) {
        return true;
      }
    }
    return false;
  }

  private static ModelType getModelType(final NodeData node) {
    for (final String label : node.labels) {
      final ModelType type = LABEL_TO_TYPE.get(label);
      if (type != null) {
        return type;
      }
    }
    Log.warnf("Encountered unmapped node labels: %s", node.labels);
    return ModelType.UNKNOWN;
  }

  private static Map<String, MetricValue> extractMetrics(final Map<String, Object> properties) {
    final String metricsPropertyPrefix = "metrics.";
    final Map<String, Double> metrics = new HashMap<>();
    properties.forEach(
        (k, v) -> {
          if (k.startsWith(metricsPropertyPrefix) && v instanceof Number n) {
            metrics.put(k.substring(metricsPropertyPrefix.length()), n.doubleValue());
          }
        });
    return MetricValue.fromMap(metrics);
  }
}
