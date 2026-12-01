package net.explorviz.landscape.api.v3.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import java.util.Map;

/**
 * Accumulated metrics of a commit over only the files a filter keeps, in the shape of the
 * corresponding fields of {@link CommitNodeDto}.
 *
 * @param metrics Summed metrics of the kept files, and their number as {@code fileCount}
 * @param metricFileCounts For each metric the number of kept files that have it
 */
public record FilteredCommitMetricsDto(
    Map<String, Double> metrics,
    @JsonInclude(Include.NON_EMPTY) Map<String, Double> metricFileCounts) {}
