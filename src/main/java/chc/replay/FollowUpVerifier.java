package chc.replay;

import chc.explain.RepoReader;
import chc.history.ChangeKind;
import chc.history.ChangedFile;
import chc.history.Transaction;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Range;
import com.github.javaparser.ast.body.TypeDeclaration;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

final class FollowUpVerifier {

  private static final Duration WINDOW = Duration.ofDays(7);
  private static final int NEXT_COMMITS = 5;
  private static final Pattern IDENTIFIER = Pattern.compile("\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*");

  record Evidence(String sha, String path, String side, int lineNumber, String line) {}

  private final RepoReader repo;
  private final JavaParser parser = new JavaParser(
      new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));

  FollowUpVerifier(RepoReader repo) {
    this.repo = repo;
  }

  Map<String, Evidence> verify(
      List<Transaction> commits, int seedIndex, SeedEdit edit, Set<String> candidates)
      throws IOException {
    Transaction seed = commits.get(seedIndex);
    String author = repo.authorOf(seed.sha());
    Map<String, Evidence> hits = new LinkedHashMap<>();
    for (int i = seedIndex; i < commits.size() && i - seedIndex <= NEXT_COMMITS; i++) {
      Transaction commit = commits.get(i);
      if (commit.commitTime().isAfter(seed.commitTime().plus(WINDOW))
          || hits.size() == candidates.size()) {
        break;
      }
      if (commit.changedFiles().isEmpty()
          || (i != seedIndex && (author == null || !Objects.equals(author, repo.authorOf(commit.sha()))
              || !repo.descendsFrom(commit.sha(), seed.sha())))) {
        continue;
      }
      String parent = repo.parentOf(commit.sha());
      for (ChangedFile file : commit.changedFiles()) {
        if (!file.path().endsWith(".java")) {
          continue;
        }
        String oldPath = file.kind() == ChangeKind.ADD ? null
            : file.oldPath() == null ? file.path() : file.oldPath();
        String newPath = file.kind() == ChangeKind.DELETE ? null : file.path();
        String before = oldPath == null ? null : repo.read(parent, oldPath);
        String after = newPath == null ? null : repo.read(commit.sha(), newPath);
        RepoReader.LineDiff diff = RepoReader.changedCodeLines(parent, oldPath, before, newPath, after);
        if (diff != null) {
          record(commit.sha(), newPath, "added", after, diff.addedLines(), diff.added(),
              candidates, edit.identifiers(), hits);
          record(commit.sha(), oldPath, "removed", before, diff.removedLines(), diff.removed(),
              candidates, edit.identifiers(), hits);
        }
      }
    }
    return hits;
  }

  private void record(
      String sha, String path, String side, String source, List<Integer> numbers, List<String> code,
      Set<String> candidates, Set<String> identifiers, Map<String, Evidence> hits) {
    if (code.stream().noneMatch(line -> mentions(line, identifiers))) {
      return;
    }
    Map<String, Range> types = new HashMap<>();
    parser.parse(source).getResult().ifPresent(unit -> {
      for (TypeDeclaration<?> type : unit.findAll(TypeDeclaration.class)) {
        type.getFullyQualifiedName().filter(candidates::contains).ifPresent(fqn ->
            type.getRange().ifPresent(range -> types.put(fqn, range)));
      }
    });
    if (types.isEmpty()) {
      return;
    }
    List<String> original = List.of(source.split("\\R", -1));
    for (int i = 0; i < numbers.size(); i++) {
      if (!mentions(code.get(i), identifiers)) {
        continue;
      }
      int line = numbers.get(i);
      for (var type : types.entrySet()) {
        Range range = type.getValue();
        if (line >= range.begin.line && line <= range.end.line) {
          hits.putIfAbsent(type.getKey(),
              new Evidence(sha, path, side, line, original.get(line - 1).strip()));
        }
      }
    }
  }

  private static boolean mentions(String line, Set<String> identifiers) {
    return IDENTIFIER.matcher(line).results().anyMatch(m -> identifiers.contains(m.group()));
  }
}
