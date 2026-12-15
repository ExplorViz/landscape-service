package net.explorviz.landscape.ogm;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.neo4j.ogm.annotation.GeneratedValue;
import org.neo4j.ogm.annotation.Id;
import org.neo4j.ogm.annotation.NodeEntity;
import org.neo4j.ogm.annotation.Properties;
import org.neo4j.ogm.annotation.Relationship;
import org.neo4j.ogm.annotation.typeconversion.DateLong;

/** Represents a git commit. */
@NodeEntity
public class Commit {

  /**
   * Use a generated ID as opposed to the commit hash since the same commit could theoretically
   * appear in multiple landscapes.
   */
  @Id @GeneratedValue private Long id;

  private String hash;

  @DateLong private Instant authorDate;

  @DateLong private Instant commitDate;

  /** Full commit message. Missing for commits analyzed before messages were sent. */
  private String message;

  @Relationship(type = "BELONGS_TO", direction = Relationship.Direction.OUTGOING)
  private Branch branch;

  @Relationship(type = "HAS_FIRST_PARENT", direction = Relationship.Direction.OUTGOING)
  private Commit firstParentCommit;

  @Relationship(type = "HAS_MISC_PARENT", direction = Relationship.Direction.OUTGOING)
  private final Set<Commit> miscParentCommits = new HashSet<>();

  @Relationship(type = "CONTAINS", direction = Relationship.Direction.OUTGOING)
  private final Set<FileRevision> fileRevisions = new HashSet<>();

  @Relationship(type = "ADDED", direction = Relationship.Direction.OUTGOING)
  private final Set<FileRevision> addedFileRevisions = new HashSet<>();

  @Relationship(type = "DELETED", direction = Relationship.Direction.OUTGOING)
  private final Set<FileRevision> deletedFileRevisions = new HashSet<>();

  @Relationship(type = "MODIFIED", direction = Relationship.Direction.OUTGOING)
  private final Set<FileRevision> modifiedFileRevisions = new HashSet<>();

  @Relationship(type = "IS_TAGGED_WITH", direction = Relationship.Direction.OUTGOING)
  private final Set<Tag> tags = new HashSet<>();

  @Relationship(type = "AUTHORED", direction = Relationship.Direction.INCOMING)
  private Contributor author;

  /**
   * Accumulated commit metrics, computed once every linked file revision has {@code hasFileData =
   * true}. Includes {@code fileCount} (number of linked {@link FileRevision} nodes) and sums of
   * each {@code metrics.*} property across those file revisions.
   */
  @Properties private final Map<String, Double> metrics = new HashMap<>();

  /**
   * For each accumulated metric the number of linked {@link FileRevision} nodes that have it, i.e.
   * the divisor for averages.
   */
  @Properties private final Map<String, Double> metricFileCounts = new HashMap<>();

  private boolean hasAccumulatedMetrics;

  public Commit() {
    // Empty constructor required by Neo4j OGM
  }

  public Commit(final String hash) {
    this.hash = hash;
  }

  public void addAddedFileRevision(final FileRevision fileRevision) {
    addedFileRevisions.add(fileRevision);
  }

  public void addAddedFileRevisions(final Iterable<FileRevision> fileRevisions) {
    for (final FileRevision fileRevision : fileRevisions) {
      addedFileRevisions.add(fileRevision);
    }
  }

  public void addDeletedFileRevision(final FileRevision fileRevision) {
    deletedFileRevisions.add(fileRevision);
  }

  public void addModifiedFileRevision(final FileRevision fileRevision) {
    modifiedFileRevisions.add(fileRevision);
  }

  public void addModifiedFileRevisions(final Iterable<FileRevision> fileRevisions) {
    for (final FileRevision fileRevision : fileRevisions) {
      modifiedFileRevisions.add(fileRevision);
    }
  }

  public Long getId() {
    return id;
  }

  public String getHash() {
    return hash;
  }

  public Branch getBranch() {
    return branch;
  }

  public void setBranch(final Branch branch) {
    this.branch = branch;
  }

  public Optional<Commit> getFirstParentCommit() {
    return Optional.ofNullable(firstParentCommit);
  }

  public void setFirstParentCommit(final Commit firstParentCommit) {
    this.firstParentCommit = firstParentCommit;
  }

  public Set<Commit> getMiscParentCommits() {
    return Set.copyOf(miscParentCommits);
  }

  public void addMiscParentCommit(final Commit miscParentCommit) {
    miscParentCommits.add(miscParentCommit);
  }

  /** Returns all git parents: first parent followed by misc parents. */
  public Set<Commit> getParentCommits() {
    final Set<Commit> allParents = new LinkedHashSet<>();
    getFirstParentCommit().ifPresent(allParents::add);
    allParents.addAll(miscParentCommits);
    return Set.copyOf(allParents);
  }

  public Set<FileRevision> getFileRevisions() {
    return Set.copyOf(fileRevisions);
  }

  public void addFileRevision(final FileRevision fileRevision) {
    fileRevisions.add(fileRevision);
  }

  public Instant getCommitDate() {
    return commitDate;
  }

  public void setCommitDate(final Instant commitDate) {
    this.commitDate = commitDate;
  }

  public String getMessage() {
    return message;
  }

  public void setMessage(final String message) {
    this.message = message;
  }

  public Instant getAuthorDate() {
    return authorDate;
  }

  public void setAuthorDate(final Instant authorDate) {
    this.authorDate = authorDate;
  }

  public Set<Tag> getTags() {
    return Set.copyOf(tags);
  }

  public void addTag(final Tag tag) {
    tags.add(tag);
  }

  public Contributor getAuthor() {
    return author;
  }

  public void setAuthor(final Contributor author) {
    this.author = author;
  }

  public Map<String, Double> getMetrics() {
    return Map.copyOf(metrics);
  }

  public void setMetrics(final Map<String, Double> metrics) {
    this.metrics.clear();
    this.metrics.putAll(metrics);
  }

  public Map<String, Double> getMetricFileCounts() {
    return Map.copyOf(metricFileCounts);
  }

  public void setMetricFileCounts(final Map<String, Double> metricFileCounts) {
    this.metricFileCounts.clear();
    this.metricFileCounts.putAll(metricFileCounts);
  }

  public boolean isHasAccumulatedMetrics() {
    return hasAccumulatedMetrics;
  }

  public void setHasAccumulatedMetrics(final boolean hasAccumulatedMetrics) {
    this.hasAccumulatedMetrics = hasAccumulatedMetrics;
  }
}
