package chc.history;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import org.junit.jupiter.api.Test;

class InterfaceStabilityCalculatorTest {

  @Test
  void noCommitTouchingClassDefaultsToStableK() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Bar.java", """
          package pkg;
          public class Bar {
            public void ping() {}
          }
          """);
      repo.commit("add Bar");
      var history = new HistoryExtractor().extract(repo.workingDir());
      double k = InterfaceStabilityCalculator.k(repo.workingDir(), history, "pkg.Foo");
      assertThat(k).isEqualTo(1.0);
    }
  }

  @Test
  void allTouchingCommitsInterfaceChangingGivesZero() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
          }
          """);
      repo.commit("add Foo");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
            public void b() {}
          }
          """);
      repo.commit("add public method b");
      var history = new HistoryExtractor().extract(repo.workingDir());
      double k = InterfaceStabilityCalculator.k(repo.workingDir(), history, "pkg.Foo");
      assertThat(k).isEqualTo(0.0);
    }
  }

  @Test
  void bodyOnlyAndPrivateFieldChangesDoNotCountAsInterfaceChanging() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
            private int hidden = 1;
          }
          """);
      repo.commit("add Foo");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() { int x = 1; }
            private int hidden = 2;
          }
          """);
      repo.commit("body-only and private-field-only edit");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() { int x = 1; }
            public void b() {}
            private int hidden = 2;
          }
          """);
      repo.commit("add public method b (interface change)");
      var history = new HistoryExtractor().extract(repo.workingDir());
      double k = InterfaceStabilityCalculator.k(repo.workingDir(), history, "pkg.Foo");
      // ADD is excluded: counted commits are the two edits, one of which changes the
      // interface, so k = 1 - 1/2.
      assertThat(k).isEqualTo(0.5);
    }
  }

  @Test
  void addOnlyClassDefaultsToStableK() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Fresh.java", """
          package pkg;
          public class Fresh {
            public void a() {}
          }
          """);
      repo.commit("add Fresh");
      var history = new HistoryExtractor().extract(repo.workingDir());
      double k = InterfaceStabilityCalculator.k(repo.workingDir(), history, "pkg.Fresh");
      // The only touching commit is the ADD, excluded — no counted evidence, absence default.
      assertThat(k).isEqualTo(1.0);
    }
  }

  @Test
  void renamedClassWithUnchangedShapeIsNotInterfaceChanging() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Old.java", """
          package pkg;
          public class Old {
            public void a() {}
          }
          """);
      repo.commit("add Old");
      repo.deleteFile("pkg/Old.java");
      repo.writeFile("pkg/New.java", """
          package pkg;
          public class New {
            public void a() {}
          }
          """);
      repo.commit("rename Old to New");
      var history = new HistoryExtractor().extract(repo.workingDir());
      double k = InterfaceStabilityCalculator.k(repo.workingDir(), history, "pkg.New");
      assertThat(k).isEqualTo(1.0);
    }
  }

  @Test
  void renamedClassWithSignatureChangeIsInterfaceChanging() throws Exception {
    // Discriminates a correctly-paired rename from an undetected one: an undetected rename
    // degenerates to an unpaired ADD, which is excluded from k's counting entirely and would
    // also read as k == 1.0 — same as the unchanged-shape case above. Only a real pairing with
    // a real shape delta can produce k == 0.0 here.
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Old.java", """
          package pkg;
          public class Old {
            public void a() {}
            public void b() {}
            public void c() {}
          }
          """);
      repo.commit("add Old");
      repo.deleteFile("pkg/Old.java");
      repo.writeFile("pkg/New.java", """
          package pkg;
          public class New {
            public void a() {}
            public void b() {}
            public void c() {}
            public void d() {}
          }
          """);
      repo.commit("rename Old to New, add public d");
      var history = new HistoryExtractor().extract(repo.workingDir());
      double k = InterfaceStabilityCalculator.k(repo.workingDir(), history, "pkg.New");
      assertThat(k).isEqualTo(0.0);
    }
  }
}
