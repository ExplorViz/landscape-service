package net.explorviz.landscape.api.v3.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Represents a single commit within a branch, including accumulated repository-level metrics when
 * available.
 *
 * @param hash Git commit hash
 * @param commitDate Commit timestamp from version control
 * @param metrics Summed metrics across all file revisions in this commit
 * @param metricFileCounts For each metric the number of file revisions in this commit that have it,
 *     i.e. the divisor for averages. Missing for commits that were accumulated without it
 * @param hasAccumulatedMetrics Whether all file revisions have been analyzed and metrics were
 *     aggregated
 * @param tags Git tag names associated with this commit
 * @param author Commit author identity when available
 * @param parents Hashes of the commit's parents, the first parent first. Missing for root commits
 * @param message Full commit message. Missing for commits analyzed before messages were sent
 */
public record CommitNodeDto(
    String hash,
    @JsonInclude(Include.NON_NULL) Instant commitDate,
    @JsonInclude(Include.NON_EMPTY) Map<String, Double> metrics,
    @JsonInclude(Include.NON_EMPTY) Map<String, Double> metricFileCounts,
    boolean hasAccumulatedMetrics,
    @JsonInclude(Include.NON_EMPTY) List<String> tags,
    @JsonInclude(Include.NON_NULL) CommitAuthorDto author,
    @JsonInclude(Include.NON_EMPTY) List<String> parents,
    @JsonInclude(Include.NON_EMPTY) String message) {}
