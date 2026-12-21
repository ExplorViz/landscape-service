package net.explorviz.landscape.ogm;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import net.explorviz.landscape.proto.AnalysisConfiguration;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;
import org.neo4j.ogm.annotation.Properties;
import org.neo4j.ogm.annotation.Relationship;
import org.neo4j.ogm.annotation.typeconversion.DateLong;

/**
 * A run of the code-analyzer on a repository, with the configuration it ran with. Options that were
 * not configured are {@code null}.
 */
@NodeEntity
public class AnalysisRun {

  public static final String HAS_ANALYSIS_RUN = "HAS_ANALYSIS_RUN";

  @Id @GeneratedValue private Long id;

  @DateLong private Instant startTime;

  @Relationship(type = HAS_ANALYSIS_RUN, direction = Relationship.Direction.INCOMING)
  private Repository repository;

  private String runMode;
  private String repositoryPath;
  private String repositoryUrl;
  private String branch;
  private boolean analyzeAllBranches;
  private String includeExpressions;
  private String excludeExpressions;

  /** Application name -> root application path relative to the repository root. */
  @Properties private final Map<String, String> applicationPaths = new HashMap<>();

  private boolean includeDataStructures;
  private String startCommit;
  private String endCommit;
  private Integer commitAnalysisLimit;
  private Integer commitSamplingInterval;
  private String commitSamplingPeriod;
  private Integer maxLocForFullAnalysis;
  private boolean firstParentCommitsOnly;
  private boolean skipCommitsWithoutRelevantFileChanges;
  private boolean anonymized;
  private boolean fetchSocialData;
  private boolean syncSocialWindow;
  private String fetchEndDate;
  private Integer socialDataTimeFrameDays;
  private boolean analyzeJavaDependencies;

  public AnalysisRun() {
    // Empty constructor required by Neo4j OGM
  }

  /**
   * Creates the run of an analysis.
   *
   * @param repository the analyzed repository
   * @param startTime when the run started
   * @param configuration the configuration the run started with
   */
  public AnalysisRun(
      final Repository repository,
      final Instant startTime,
      final AnalysisConfiguration configuration) {
    this.repository = repository;
    this.startTime = startTime;
    this.runMode = blankToNull(configuration.getRunMode());
    this.repositoryPath = blankToNull(configuration.getRepositoryPath());
    this.repositoryUrl = blankToNull(configuration.getRepositoryUrl());
    this.branch = blankToNull(configuration.getBranch());
    this.analyzeAllBranches = configuration.getAnalyzeAllBranches();
    this.includeExpressions = blankToNull(configuration.getIncludeExpressions());
    this.excludeExpressions = blankToNull(configuration.getExcludeExpressions());
    this.applicationPaths.putAll(configuration.getApplicationPathsMap());
    this.includeDataStructures = configuration.getIncludeDataStructures();
    this.startCommit = blankToNull(configuration.getStartCommit());
    this.endCommit = blankToNull(configuration.getEndCommit());
    this.commitAnalysisLimit =
        configuration.hasCommitAnalysisLimit() ? configuration.getCommitAnalysisLimit() : null;
    this.commitSamplingInterval =
        configuration.hasCommitSamplingInterval()
            ? configuration.getCommitSamplingInterval()
            : null;
    this.commitSamplingPeriod = blankToNull(configuration.getCommitSamplingPeriod());
    this.maxLocForFullAnalysis =
        configuration.hasMaxLocForFullAnalysis() ? configuration.getMaxLocForFullAnalysis() : null;
    this.firstParentCommitsOnly = configuration.getFirstParentCommitsOnly();
    this.skipCommitsWithoutRelevantFileChanges =
        configuration.getSkipCommitsWithoutRelevantFileChanges();
    this.anonymized = configuration.getAnonymized();
    this.fetchSocialData = configuration.getFetchSocialData();
    this.syncSocialWindow = configuration.getSyncSocialWindow();
    this.fetchEndDate = blankToNull(configuration.getFetchEndDate());
    this.socialDataTimeFrameDays =
        configuration.hasSocialDataTimeFrameDays()
            ? configuration.getSocialDataTimeFrameDays()
            : null;
    this.analyzeJavaDependencies = configuration.getAnalyzeJavaDependencies();
  }

  private static String blankToNull(final String value) {
    return value == null || value.isBlank() ? null : value;
  }

  public Long getId() {
    return id;
  }

  public Instant getStartTime() {
    return startTime;
  }

  public Repository getRepository() {
    return repository;
  }

  public String getRunMode() {
    return runMode;
  }

  public String getRepositoryPath() {
    return repositoryPath;
  }

  public String getRepositoryUrl() {
    return repositoryUrl;
  }

  public String getBranch() {
    return branch;
  }

  public boolean isAnalyzeAllBranches() {
    return analyzeAllBranches;
  }

  public String getIncludeExpressions() {
    return includeExpressions;
  }

  public String getExcludeExpressions() {
    return excludeExpressions;
  }

  public Map<String, String> getApplicationPaths() {
    return Map.copyOf(applicationPaths);
  }

  public boolean isIncludeDataStructures() {
    return includeDataStructures;
  }

  public String getStartCommit() {
    return startCommit;
  }

  public String getEndCommit() {
    return endCommit;
  }

  public Integer getCommitAnalysisLimit() {
    return commitAnalysisLimit;
  }

  public Integer getCommitSamplingInterval() {
    return commitSamplingInterval;
  }

  public String getCommitSamplingPeriod() {
    return commitSamplingPeriod;
  }

  public Integer getMaxLocForFullAnalysis() {
    return maxLocForFullAnalysis;
  }

  public boolean isFirstParentCommitsOnly() {
    return firstParentCommitsOnly;
  }

  public boolean isSkipCommitsWithoutRelevantFileChanges() {
    return skipCommitsWithoutRelevantFileChanges;
  }

  public boolean isAnonymized() {
    return anonymized;
  }

  public boolean isFetchSocialData() {
    return fetchSocialData;
  }

  public boolean isSyncSocialWindow() {
    return syncSocialWindow;
  }

  public boolean isAnalyzeJavaDependencies() {
    return analyzeJavaDependencies;
  }

  public String getFetchEndDate() {
    return fetchEndDate;
  }

  public Integer getSocialDataTimeFrameDays() {
    return socialDataTimeFrameDays;
  }
}
