package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StructuralProjectSourceRootsTest {

  @Test
  void collapsesFilesUnderTheSamePackageTreeToOneRoot(@TempDir Path tempDir) throws IOException {
    StructuralFixture fixture =
        StructuralFixture.create(tempDir)
            .write("pkg/a/A.java", "package pkg.a; class A {}")
            .write("pkg/b/B.java", "package pkg.b; class B {}");

    List<Path> roots = ProjectSourceRoots.discover(fixture.root());

    assertThat(roots).containsExactly(fixture.root().resolve("src/main/java"));
  }

  @Test
  void discoversSeparateRootsForSeparateModules(@TempDir Path tempDir) throws IOException {
    Path moduleA = tempDir.resolve("module-a");
    Path moduleB = tempDir.resolve("module-b");
    StructuralFixture.create(moduleA).write("pkg/a/A.java", "package pkg.a; class A {}");
    StructuralFixture.create(moduleB).write("pkg/b/B.java", "package pkg.b; class B {}");

    List<Path> roots = ProjectSourceRoots.discover(tempDir);

    assertThat(roots)
        .containsExactlyInAnyOrder(
            moduleA.resolve("src/main/java"), moduleB.resolve("src/main/java"));
  }

  @Test
  void defaultPackageFileRootsAtItsOwnDirectory(@TempDir Path tempDir) throws IOException {
    java.nio.file.Files.createDirectories(tempDir);
    java.nio.file.Files.writeString(tempDir.resolve("Main.java"), "class Main {}");

    List<Path> roots = ProjectSourceRoots.discover(tempDir);

    assertThat(roots).containsExactly(tempDir);
  }

  @Test
  void resolvesTheRootOfARecordFileRatherThanSkippingIt(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir).write("pkg/PointRecord.java", "package pkg; record PointRecord(int x, int y) {}");

    List<Path> roots = ProjectSourceRoots.discover(tempDir);

    assertThat(roots).containsExactly(tempDir.resolve("src/main/java"));
  }

  @Test
  void ignoresFilesUnderGitDirectory(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir).write("pkg/a/A.java", "package pkg.a; class A {}");
    Path gitDir = tempDir.resolve(".git").resolve("pkg");
    java.nio.file.Files.createDirectories(gitDir);
    java.nio.file.Files.writeString(gitDir.resolve("Ghost.java"), "package pkg; class Ghost {}");

    List<Path> roots = ProjectSourceRoots.discover(tempDir);

    assertThat(roots).containsExactly(tempDir.resolve("src/main/java"));
  }

  @Test
  void skipsAFileWhosePackageDoesNotMatchItsDirectory(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir).write("pkg/a/A.java", "package pkg.a; class A {}");
    Path attic = tempDir.resolve("attic");
    java.nio.file.Files.createDirectories(attic);
    java.nio.file.Files.writeString(attic.resolve("Old.java"), "package com.example.deep.pkg; class Old {}");

    List<Path> roots = ProjectSourceRoots.discover(tempDir);

    assertThat(roots).containsExactly(tempDir.resolve("src/main/java"));
  }

  @Test
  void aRelativeProjectRootWithAMismatchedFileDoesNotCrash(@TempDir Path tempDir) throws IOException {
    java.nio.file.Files.writeString(tempDir.resolve("Shallow.java"), "package a.b.c.d; class Shallow {}");
    StructuralFixture.create(tempDir).write("pkg/a/A.java", "package pkg.a; class A {}");
    Path relative = Path.of("").toAbsolutePath().relativize(tempDir);

    List<Path> roots = ProjectSourceRoots.discover(relative);

    assertThat(roots).containsExactly(relative.resolve("src/main/java"));
  }
}
