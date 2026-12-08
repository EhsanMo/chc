package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackageNameReaderTest {

  @Test
  void readsASimplePackageDeclaration() {
    assertThat(PackageNameReader.read("package pkg.a;\nclass A {}")).isEqualTo("pkg.a");
  }

  @Test
  void returnsEmptyForTheDefaultPackage() {
    assertThat(PackageNameReader.read("class Main {}")).isEmpty();
  }

  @Test
  void returnsEmptyForAModuleInfoFile() {
    assertThat(PackageNameReader.read("module foo.bar {\n  requires java.base;\n}")).isEmpty();
  }

  @Test
  void skipsALeadingLineComment() {
    assertThat(PackageNameReader.read("// license header\npackage pkg.a;\nclass A {}"))
        .isEqualTo("pkg.a");
  }

  @Test
  void skipsALeadingBlockCommentEvenIfItMentionsPackage() {
    assertThat(
            PackageNameReader.read(
                "/* Copyright Acme. Do not fake a package fake.fake here. */\npackage pkg.b;\nclass B {}"))
        .isEqualTo("pkg.b");
  }

  @Test
  void skipsALeadingAnnotationForPackageInfoFiles() {
    assertThat(PackageNameReader.read("@ParametersAreNonnullByDefault\npackage pkg.c;"))
        .isEqualTo("pkg.c");
  }

  @Test
  void skipsALeadingAnnotationWithArgumentsContainingParensAndQuotes() {
    assertThat(
            PackageNameReader.read(
                "@SuppressWarnings(\"pkg(with)parens\")\npackage pkg.d;\nclass D {}"))
        .isEqualTo("pkg.d");
  }

  @Test
  void skipsMultipleLeadingAnnotations() {
    assertThat(PackageNameReader.read("@A\n@B(1)\npackage pkg.e;\nclass E {}")).isEqualTo("pkg.e");
  }

  @Test
  void readsFromADiskFile(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("A.java");
    Files.writeString(file, "package pkg.f;\nclass A {}", StandardCharsets.UTF_8);

    assertThat(PackageNameReader.read(file)).isEqualTo("pkg.f");
  }

  @Test
  void doesNotThrowOnInvalidUtf8BytesElsewhereInTheFile(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("Weird.java");
    byte[] content =
        concat(
            "package pkg.g;\n// caf".getBytes(StandardCharsets.UTF_8),
            new byte[] {(byte) 0xE9}, // a lone byte that is not valid UTF-8 on its own
            " accent\nclass Weird {}".getBytes(StandardCharsets.UTF_8));
    Files.write(file, content);

    assertThat(PackageNameReader.read(file)).isEqualTo("pkg.g");
  }

  @Test
  void skipsACommentImmediatelyAfterThePackageKeywordWithNoSpace() {
    assertThat(PackageNameReader.read("package/*x*/pkg.h;\nclass H {}")).isEqualTo("pkg.h");
  }

  @Test
  void skipsACommentBetweenThePackageKeywordAndTheNameAfterWhitespace() {
    assertThat(PackageNameReader.read("package\n/*x*/pkg.i;\nclass I {}")).isEqualTo("pkg.i");
  }

  private static byte[] concat(byte[]... parts) throws IOException {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    for (byte[] part : parts) {
      out.write(part);
    }
    return out.toByteArray();
  }
}
