package chc.changes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@link BodyStubber} must stub only bodies that are byte-identical on both sides, and the
 * stubbed texts must yield the same {@link MemberDiffer} result as the full texts.
 */
final class BodyStubberTest {

  private static final String LONG =
      "{\n    int total = 0;\n    for (int i = 0; i < 10; i++) {\n      total += i * 2;\n    }\n    return total;\n  }";
  private static final String LONG2 =
      "{\n    int sum = 1;\n    for (int i = 0; i < 20; i++) {\n      sum *= i + 1;\n    }\n    return sum;\n  }";
  private static final String LONG3 = LONG2.replace("sum *= i + 1", "sum *= i + 2");

  private static String cls(String members) {
    return "class A {\n" + members + "}\n";
  }

  @Test
  void identicalLongBodyIsStubbedOnBothSides() {
    String oldText = cls("  int f() " + LONG + "\n");
    String newText = cls("  int f() " + LONG + "\n");

    String[] result = BodyStubber.stub(oldText, newText);

    assertThat(result).containsExactly(cls("  int f() {}\n"), cls("  int f() {}\n"));
  }

  @Test
  void changedBodyIsNotStubbed() {
    String oldText = cls("  int f() " + LONG + "\n");
    String newText = cls("  int f() " + LONG.replace("i * 2", "i * 3") + "\n");

    assertThat(BodyStubber.stub(oldText, newText)).containsExactly(oldText, newText);
  }

  @Test
  void bodyShorterThan80CharsIsNotStubbed() {
    String text = cls("  int f() {\n    return 1;\n  }\n");

    assertThat(BodyStubber.stub(text, text)).containsExactly(text, text);
  }

  @Test
  void bracesInStringsCharsCommentsAndTextBlocksDoNotConfuse() {
    String body =
        "{\n"
            + "    String s = \"}{\";\n"
            + "    char c = '}';\n"
            + "    // } {\n"
            + "    /* { */\n"
            + "    String t = \"\"\"\n"
            + "      }\n"
            + "      \"\"\";\n"
            + "    return s.length() + c + t.length();\n"
            + "  }";
    String text = cls("  int f() " + body + "\n  int g() { return 1; }\n");

    String[] result = BodyStubber.stub(text, text);

    String expected = cls("  int f() {}\n  int g() { return 1; }\n");
    assertThat(result).containsExactly(expected, expected);
  }

  @Test
  void lambdaAndAnonymousClassInsideBodyAreSwallowedByEnclosingMethod() {
    String body =
        "{\n"
            + "    Runnable r = () -> { int x = 1; };\n"
            + "    Object o = new Object() { void h() { int y = 2; } };\n"
            + "    int total = 0;\n"
            + "    return total;\n"
            + "  }";
    String text = cls("  int f() " + body + "\n");

    String[] result = BodyStubber.stub(text, text);

    assertThat(result).containsExactly(cls("  int f() {}\n"), cls("  int f() {}\n"));
  }

  @Test
  void fieldInitializerAnonymousClassMethodIsNotStubbed() {
    String text = cls("  Runnable r = new Runnable() {\n    public void run() " + LONG + "\n  };\n");

    assertThat(BodyStubber.stub(text, text)).containsExactly(text, text);
  }

  @Test
  void enumConstantBodiesAreNotStubbedButEnumMethodIs() {
    String text =
        "enum E {\n  A(1) { int v() " + LONG + " },\n  B(2);\n  int m() " + LONG2 + "\n}\n";
    String expected =
        "enum E {\n  A(1) { int v() " + LONG + " },\n  B(2);\n  int m() {}\n}\n";

    assertThat(BodyStubber.stub(text, text)).containsExactly(expected, expected);
  }

  @Test
  void recordCompactConstructorIsNotStubbedButRecordMethodIs() {
    String text =
        "record P(int x) {\n"
            + "  P {\n"
            + "    if (x < 0) {\n"
            + "      throw new IllegalArgumentException(\"negative x value is not allowed for this record\");\n"
            + "    }\n"
            + "  }\n"
            + "  int twice() "
            + LONG
            + "\n}\n";
    String expected = text.replace(LONG, "{}");

    assertThat(BodyStubber.stub(text, text)).containsExactly(expected, expected);
  }

  @Test
  void nestedClassMethodsAreScopedByEnclosingType() {
    String oldText =
        "class Outer {\n  static class A {\n    int f() "
            + LONG
            + "\n  }\n  static class B {\n    int f() "
            + LONG2
            + "\n  }\n}\n";
    String newText =
        "class Outer {\n  static class A {\n    int f() "
            + LONG2
            + "\n  }\n  static class B {\n    int f() "
            + LONG
            + "\n  }\n}\n";

    assertThat(BodyStubber.stub(oldText, newText)).containsExactly(oldText, newText);
  }

  @Test
  void identicalNestedMethodIsStubbedInItsOwnClassOnly() {
    String oldText =
        "class Outer {\n  static class A {\n    int f() "
            + LONG
            + "\n  }\n  static class B {\n    int f() "
            + LONG2
            + "\n  }\n}\n";
    String newText =
        "class Outer {\n  static class A {\n    int f() "
            + LONG
            + "\n  }\n  static class B {\n    int f() "
            + LONG3
            + "\n  }\n}\n";

    String[] result = BodyStubber.stub(oldText, newText);

    assertThat(result[0])
        .isEqualTo(
            "class Outer {\n  static class A {\n    int f() {}\n  }\n  static class B {\n    int f() "
                + LONG2
                + "\n  }\n}\n");
    assertThat(result[1])
        .isEqualTo(
            "class Outer {\n  static class A {\n    int f() {}\n  }\n  static class B {\n    int f() "
                + LONG3
                + "\n  }\n}\n");
  }

  @Test
  void overloadsWithDifferentHeadersAreKeyedSeparately() {
    String oldText = cls("  int f(int a) " + LONG + "\n  int f(String a) " + LONG2 + "\n");
    String newText = cls("  int f(int a) " + LONG + "\n  int f(String a) " + LONG3 + "\n");

    String[] result = BodyStubber.stub(oldText, newText);

    assertThat(result[0]).isEqualTo(cls("  int f(int a) {}\n  int f(String a) " + LONG2 + "\n"));
    assertThat(result[1]).isEqualTo(cls("  int f(int a) {}\n  int f(String a) " + LONG3 + "\n"));
  }

  @Test
  void sameHeaderTwiceIsPairedByOccurrenceIndex() {
    String oldText = cls("  void f() " + LONG + "\n  void f() " + LONG2 + "\n");
    String newText = cls("  void f() " + LONG + "\n  void f() " + LONG3 + "\n");

    String[] result = BodyStubber.stub(oldText, newText);

    assertThat(result[0]).isEqualTo(cls("  void f() {}\n  void f() " + LONG2 + "\n"));
    assertThat(result[1]).isEqualTo(cls("  void f() {}\n  void f() " + LONG3 + "\n"));
  }

  @Test
  void unbalancedBracesOrUnterminatedCommentReturnInputs() {
    String missingBrace = cls("  int f() " + LONG + "\n").replaceFirst("\\}\n$", "\n");
    String openComment = cls("  int f() " + LONG + "\n") + "/* open";

    assertThat(BodyStubber.stub(missingBrace, missingBrace))
        .containsExactly(missingBrace, missingBrace);
    assertThat(BodyStubber.stub(openComment, openComment))
        .containsExactly(openComment, openComment);
  }

  @Test
  void killSwitchOffReturnsInputsUnchanged() {
    String text = cls("  int f() " + LONG + "\n");
    String previous = System.getProperty("chc.stubBodies");
    System.setProperty("chc.stubBodies", "false");
    try {
      assertThat(BodyStubber.enabled()).isFalse();
      assertThat(BodyStubber.stub(text, text)).containsExactly(text, text);
    } finally {
      if (previous == null) {
        System.clearProperty("chc.stubBodies");
      } else {
        System.setProperty("chc.stubBodies", previous);
      }
    }
  }

  @Test
  void stubbedAndFullTextsGiveSameMemberDiff() {
    String oldText =
        "package pkg;\n"
            + "\n"
            + "import java.util.ArrayList;\n"
            + "import java.util.List;\n"
            + "\n"
            + "public class Widget {\n"
            + "  private final List<String> items = new ArrayList<>();\n"
            + "  private final Runnable tick = new Runnable() {\n"
            + "    public void run() {\n"
            + "      int count = 0;\n"
            + "      for (int i = 0; i < 100; i++) {\n"
            + "        count += i;\n"
            + "      }\n"
            + "      items.add(\"tick\" + count);\n"
            + "    }\n"
            + "  };\n"
            + "\n"
            + "  public Widget(String name) {\n"
            + "    items.add(name);\n"
            + "    items.add(\"created \" + name + \" with a long initial note for the record\");\n"
            + "  }\n"
            + "\n"
            + "  public int total(int factor) {\n"
            + "    int total = 0;\n"
            + "    for (String item : items) {\n"
            + "      total += item.length() * factor;\n"
            + "    }\n"
            + "    return total;\n"
            + "  }\n"
            + "\n"
            + "  public void add(String s) {\n"
            + "    items.add(s.trim());\n"
            + "  }\n"
            + "\n"
            + "  static class Inner {\n"
            + "    int size(List<String> xs) {\n"
            + "      int size = 0;\n"
            + "      for (String x : xs) {\n"
            + "        size += x.length() * 2;\n"
            + "        size += x.isEmpty() ? 1 : 0;\n"
            + "      }\n"
            + "      return size;\n"
            + "    }\n"
            + "  }\n"
            + "\n"
            + "  enum Kind {\n"
            + "    A(1) {\n"
            + "      int code() {\n"
            + "        return 10 + 20 + 30 + 40 + 50 + 60 + 70 + 80 + 90 + 100 + 110 + 120;\n"
            + "      }\n"
            + "    },\n"
            + "    B(2);\n"
            + "\n"
            + "    private final int v;\n"
            + "\n"
            + "    Kind(int v) {\n"
            + "      this.v = v;\n"
            + "    }\n"
            + "  }\n"
            + "\n"
            + "  record Pt(int x, int y) {\n"
            + "    Pt {\n"
            + "      if (x < 0) {\n"
            + "        throw new IllegalArgumentException(\"negative x for the point record here\");\n"
            + "      }\n"
            + "    }\n"
            + "\n"
            + "    int sum() {\n"
            + "      int sum = 0;\n"
            + "      for (int i = 0; i < 10; i++) {\n"
            + "        sum += x + y + i;\n"
            + "      }\n"
            + "      return sum;\n"
            + "    }\n"
            + "  }\n"
            + "}\n";
    String newText =
        oldText
            .replace("total += item.length() * factor;", "total += item.length() * factor + 1;")
            .replace("size += x.length() * 2;", "size += x.length() * 3;")
            .replace("items.add(s.trim());", "items.add(s.strip());")
            .replace(
                "  static class Inner {",
                "  public void clear() {\n    items.clear();\n  }\n\n  static class Inner {");

    String[] stubbed = BodyStubber.stub(oldText, newText);

    assertThat(stubbed[0]).isNotEqualTo(oldText);
    assertThat(stubbed[1]).isNotEqualTo(newText);

    Map<String, ClassSnapshot> oldFull = extract(oldText);
    Map<String, ClassSnapshot> newFull = extract(newText);
    Map<String, ClassSnapshot> oldStubbed = extract(stubbed[0]);
    Map<String, ClassSnapshot> newStubbed = extract(stubbed[1]);

    MemberDiffer.Result full = MemberDiffer.diff(oldFull, newFull);
    MemberDiffer.Result viaStubs = MemberDiffer.diff(oldStubbed, newStubbed);

    assertThat(full.changes()).isNotEmpty();
    assertThat(viaStubs.changes()).isEqualTo(full.changes());
    assertThat(viaStubs.dispatchRelevantFqns()).isEqualTo(full.dispatchRelevantFqns());
  }

  private static Map<String, ClassSnapshot> extract(String source) {
    return ClassSnapshotExtractor.extract("pkg/Widget.java", source.getBytes(StandardCharsets.UTF_8));
  }
}
