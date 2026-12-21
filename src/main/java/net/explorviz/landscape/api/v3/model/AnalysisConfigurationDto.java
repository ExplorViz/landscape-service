package net.explorviz.landscape.api.v3.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import java.util.Map;
import net.explorviz.landscape.ogm.AnalysisRun;

/**
 * Configuration of an analysis run, as the code-analyzer reported it. Options that were not
 * configured are left out.
 *
 * @param runMode How the analysis was started: "api" (REST API) or "ci" (CI pipeline)
 * @param repositoryPath Local path of the repository, if it was not cloned from a remote URL
 * @param repositoryUrl Remote clone URL of the repository
 * @param branch Branch that was analyzed (first)
 * @param analyzeAllBranches Whether all branches of the repository were analyzed
 * @param includeExpressions Comma-separated glob expressions of the files included in the analysis
 * @param excludeExpressions Comma-separated glob expressions of the files excluded from the
 *     analysis
 * @param applicationPaths Application name to root path of the application in the repository
 * @param includeDataStructures Whether data structures (classes, functions, ...) were analyzed
 * @param startCommit Configured first commit to analyze
 * @param endCommit Configured last commit to analyze
 * @param commitAnalysisLimit Maximum number of analyzed commits
 * @param commitSamplingInterval Only every n-th commit was fully analyzed
 * @param commitSamplingPeriod Only the first commit of each DAY, WEEK, MONTH or YEAR was fully
 *     analyzed
 * @param maxLocForFullAnalysis Files with more lines of code were not fully analyzed
 * @param firstParentCommitsOnly Whether only the first-parent chain of a branch was analyzed
 * @param skipCommitsWithoutRelevantFileChanges Whether commits without changes to analyzed files
 *     were skipped
 * @param anonymized Whether contributor data was pseudonymized
 * @param fetchSocialData Whether issues and pull requests were fetched
 * @param syncSocialWindow Whether the time frame of the fetched issues and pull requests matches
 *     the analyzed commits
 * @param fetchEndDate End of the time frame of the fetched issues and pull requests
 * @param socialDataTimeFrameDays Length of the time frame of the fetched issues and pull requests
 * @param analyzeJavaDependencies Whether static dependencies between Java classes were analyzed
 */
@JsonInclude(Include.NON_NULL)
public record AnalysisConfigurationDto(
    String runMode,
    String repositoryPath,
    String repositoryUrl,
    String branch,
    boolean analyzeAllBranches,
    String includeExpressions,
    String excludeExpressions,
    Map<String, String> applicationPaths,
    boolean includeDataStructures,
    String startCommit,
    String endCommit,
    Integer commitAnalysisLimit,
    Integer commitSamplingInterval,
    String commitSamplingPeriod,
    Integer maxLocForFullAnalysis,
    boolean firstParentCommitsOnly,
    boolean skipCommitsWithoutRelevantFileChanges,
    boolean anonymized,
    boolean fetchSocialData,
    boolean syncSocialWindow,
    String fetchEndDate,
    Integer socialDataTimeFrameDays,
    boolean analyzeJavaDependencies) {

  /**
   * Maps the configuration of a stored analysis run.
   *
   * @param analysisRun the analysis run
   * @return the DTO of its configuration
   */
  public static AnalysisConfigurationDto from(final AnalysisRun analysisRun) {
    return new AnalysisConfigurationDto(
        analysisRun.getRunMode(),
        analysisRun.getRepositoryPath(),
        analysisRun.getRepositoryUrl(),
        analysisRun.getBranch(),
        analysisRun.isAnalyzeAllBranches(),
        analysisRun.getIncludeExpressions(),
        analysisRun.getExcludeExpressions(),
        analysisRun.getApplicationPaths(),
        analysisRun.isIncludeDataStructures(),
        analysisRun.getStartCommit(),
        analysisRun.getEndCommit(),
        analysisRun.getCommitAnalysisLimit(),
        analysisRun.getCommitSamplingInterval(),
        analysisRun.getCommitSamplingPeriod(),
        analysisRun.getMaxLocForFullAnalysis(),
        analysisRun.isFirstParentCommitsOnly(),
        analysisRun.isSkipCommitsWithoutRelevantFileChanges(),
        analysisRun.isAnonymized(),
        analysisRun.isFetchSocialData(),
        analysisRun.isSyncSocialWindow(),
        analysisRun.getFetchEndDate(),
        analysisRun.getSocialDataTimeFrameDays(),
        analysisRun.isAnalyzeJavaDependencies());
  }
}
