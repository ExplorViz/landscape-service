package net.explorviz.landscape.api.v3.model;

import java.time.Instant;
import net.explorviz.landscape.ogm.AnalysisRun;

/**
 * A run of the code-analyzer on a repository.
 *
 * @param startTime When the run started
 * @param configuration The configuration the run started with
 */
public record AnalysisRunDto(Instant startTime, AnalysisConfigurationDto configuration) {

  /**
   * Maps a stored analysis run.
   *
   * @param analysisRun the analysis run
   * @return its DTO
   */
  public static AnalysisRunDto from(final AnalysisRun analysisRun) {
    return new AnalysisRunDto(
        analysisRun.getStartTime(), AnalysisConfigurationDto.from(analysisRun));
  }
}
