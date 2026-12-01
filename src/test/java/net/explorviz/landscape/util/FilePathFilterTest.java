package net.explorviz.landscape.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The cases of the frontend's {@code search-expression-matcher.test.ts}, which this mirrors. */
class FilePathFilterTest {

  private static boolean matches(final String path, final String expression) {
    return FilePathFilter.of(List.of(expression), List.of()).keeps(path)
        && !FilePathFilter.of(List.of(expression), List.of()).keepsEverything();
  }

  @Test
  void matchesLikeTheFrontend() {
    final Object[][] cases = {
      {"src/App.ts", "src/*.ts", true},
      {"src/nested/App.ts", "src/*.ts", false},
      {"App.ts", "**/*.ts", true},
      {"src/nested/App.ts", "**/*.ts", true},
      {"src/a.ts", "src/?.ts", true},
      {"src/ab.ts", "src/?.ts", false},
      {"src/a.ts", "src/**", true},
      {"a/b/end", "a/**end", true},
      {"file[1].ts", "file[1].ts", true},
      {"file1Xts", "file[1].ts", false},
      {"App.tsx", "*.ts", false},
      {"App.ts", "  *.ts  ", true},
      {"App.ts", "regex:^App\\.(ts|js)$", true},
      {"src/App.ts", "regex:App", true},
      {"App.ts", "regex:[", false},
      {"App.ts", " ", false},
    };
    for (final Object[] c : cases) {
      assertEquals(c[2], matches((String) c[0], (String) c[1]), c[0] + " against " + c[1]);
    }
  }

  @Test
  void keepsEverythingWithoutExpressions() {
    final FilePathFilter filter = FilePathFilter.of(List.of("", " "), List.of());
    assertTrue(filter.keepsEverything());
    assertTrue(filter.keeps("App.ts"));
    assertTrue(FilePathFilter.of(null, null).keeps("App.ts"));
  }

  @Test
  void combinesInclusionsByOrAndAppliesExclusionsAfterwards() {
    assertTrue(FilePathFilter.of(List.of("*.java", "*.ts"), List.of()).keeps("App.ts"));
    assertFalse(FilePathFilter.of(List.of("*.java", "*.ts"), List.of("App.*")).keeps("App.ts"));
    assertFalse(FilePathFilter.of(List.of(), List.of("*.ts")).keeps("App.ts"));
  }

  @Test
  void invalidExpressionsMatchNothingButStillRestrictInclusions() {
    assertFalse(FilePathFilter.of(List.of("regex:["), List.of()).keeps("App.ts"));
    assertTrue(FilePathFilter.of(List.of(), List.of("regex:[")).keeps("App.ts"));
  }
}
