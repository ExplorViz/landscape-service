package net.explorviz.landscape.api.v3.model.generic;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.List;

/**
 * Request body for uploading a generic dataset. In contrast to the flat model used for responses,
 * the upload is nested, as this is the natural shape for a client to describe a hierarchy without
 * having to invent identifiers.
 *
 * @param cities The cities of the dataset. Names must be unique within the dataset.
 */
@RegisterForReflection
public record GenericDatasetRequest(List<GenericCityRequest> cities) {}
