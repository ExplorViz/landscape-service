package net.explorviz.landscape.api.v3.model;

/** Kinds of static code dependencies between classes that can be derived from code analysis. */
public enum StaticDependencyType {
  /** A file imports a class declared in another file. */
  IMPORT,
  /** A class extends a class declared in another file. */
  EXTENDS,
  /** A class implements an interface declared in another file. */
  IMPLEMENTS,
  /** A method calls (or instantiates) a class declared in another file. */
  CALLS,
  /** A class has a field whose type is a class declared in another file. */
  USES_TYPE
}
