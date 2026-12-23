package net.explorviz.landscape.api.v3.model;

import com.fasterxml.jackson.annotation.JsonValue;

public enum CommitComparison {
  ADDED("ADDED"),
  MODIFIED("MODIFIED"),
  /**
   * The node was moved or renamed between the two commits but its content is unchanged. A node that
   * was moved and changed is {@link #MODIFIED}. Either way only the node of the second commit is
   * part of the comparison.
   */
  RENAMED("RENAMED"),
  REMOVED("REMOVED"),
  UNCHANGED("UNCHANGED");

  private final String name;

  CommitComparison(final String name) {
    this.name = name;
  }

  @JsonValue
  @Override
  public String toString() {
    return name;
  }
}
