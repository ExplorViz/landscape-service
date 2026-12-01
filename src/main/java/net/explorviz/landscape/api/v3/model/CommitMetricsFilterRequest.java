package net.explorviz.landscape.api.v3.model;

import java.util.List;

/**
 * Selects the files whose metrics are summed for each commit, with the expressions of the
 * frontend's entity filter. A file is kept if it matches one of the inclusion expressions (or none
 * is given) and none of the exclusion expressions. Expressions are globs over the path of the file
 * below its application's root, or regular expressions after the prefix {@code regex:}.
 *
 * @param inclusionExpressions Expressions of which a kept file must match one, if any is given
 * @param exclusionExpressions Expressions of which a kept file must match none
 */
public record CommitMetricsFilterRequest(
    List<String> inclusionExpressions, List<String> exclusionExpressions) {}
