package net.explorviz.landscape.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Decides whether a file is kept by the inclusion and exclusion expressions of the frontend's
 * entity filter. A file is kept if it matches one of the inclusion expressions (or none is set) and
 * none of the exclusion expressions.
 *
 * <p>Mirrors {@code search-expression-matcher.ts} of the frontend, so that the same expressions
 * select the same files: an expression is either a glob over {@code /}-separated paths ({@code *}
 * and {@code ?} stay within a segment, {@code **} crosses segments), or a regular expression after
 * the prefix {@code regex:} that may match anywhere in the path. Blank expressions are ignored. An
 * expression that does not compile matches nothing, but still counts as set, so an inclusion list
 * of only such expressions keeps nothing. Regular expressions are compiled by Java rather than
 * JavaScript, which only matters for constructs in which the two dialects differ.
 */
public final class FilePathFilter {

  private static final String REGEX_PREFIX = "regex:";
  private static final char SEPARATOR = '/';
  private static final String REGEX_METACHARACTERS = ".*+?^${}()|[]\\";

  /** Matches nothing, standing in for an expression that does not compile. */
  private static final Pattern NEVER_MATCHING = Pattern.compile("(?!)");

  private final List<Pattern> inclusions;
  private final List<Pattern> exclusions;

  private FilePathFilter(final List<Pattern> inclusions, final List<Pattern> exclusions) {
    this.inclusions = inclusions;
    this.exclusions = exclusions;
  }

  /**
   * Compiles the expressions once for testing many paths.
   *
   * @param inclusionExpressions Expressions of which a kept path must match one, if any is set
   * @param exclusionExpressions Expressions of which a kept path must match none
   */
  public static FilePathFilter of(
      final List<String> inclusionExpressions, final List<String> exclusionExpressions) {
    return new FilePathFilter(compileAll(inclusionExpressions), compileAll(exclusionExpressions));
  }

  /** Whether no expression is set, i.e. every path is kept. */
  public boolean keepsEverything() {
    return inclusions.isEmpty() && exclusions.isEmpty();
  }

  /** Whether the path is kept. */
  public boolean keeps(final String path) {
    if (!inclusions.isEmpty() && !matchesAny(path, inclusions)) {
      return false;
    }
    return !matchesAny(path, exclusions);
  }

  private static boolean matchesAny(final String path, final List<Pattern> patterns) {
    for (final Pattern pattern : patterns) {
      if (pattern.matcher(path).find()) {
        return true;
      }
    }
    return false;
  }

  private static List<Pattern> compileAll(final List<String> expressions) {
    final List<Pattern> patterns = new ArrayList<>();
    if (expressions == null) {
      return patterns;
    }
    for (final String expression : expressions) {
      if (expression == null || expression.isBlank()) {
        continue;
      }
      patterns.add(compile(expression.strip()));
    }
    return patterns;
  }

  private static Pattern compile(final String expression) {
    try {
      return expression.startsWith(REGEX_PREFIX)
          ? Pattern.compile(expression.substring(REGEX_PREFIX.length()))
          : Pattern.compile(globToRegex(expression));
    } catch (PatternSyntaxException e) {
      return NEVER_MATCHING;
    }
  }

  static String globToRegex(final String glob) {
    final StringBuilder regex = new StringBuilder("^");
    int i = 0;
    while (i < glob.length()) {
      final char c = glob.charAt(i);
      if (c == '*' && i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
        if (i + 2 < glob.length() && glob.charAt(i + 2) == SEPARATOR) {
          regex.append("(?:[^/]+/)*");
          i += 3;
        } else {
          regex.append(".*");
          i += 2;
        }
      } else if (c == '*') {
        regex.append("[^/]*");
        i++;
      } else if (c == '?') {
        regex.append("[^/]");
        i++;
      } else {
        if (REGEX_METACHARACTERS.indexOf(c) >= 0) {
          regex.append('\\');
        }
        regex.append(c);
        i++;
      }
    }
    return regex.append('$').toString();
  }
}
