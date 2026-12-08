package chc.changes;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses one revision of a {@code .java} file into a {@link ClassSnapshot} per type — including
 * named nested types, keyed by dotted FQN (e.g. {@code pkg.Outer.Inner}) — unlike {@code
 * chc.history.EntityExtractor}, which is deliberately top-level-only. Local and anonymous
 * classes are not visited: they never appear as a {@link BodyDeclaration} of an enclosing type's
 * member list, only as statements/expressions inside method bodies.
 */
public final class ClassSnapshotExtractor {

  // A thread-local JavaParser, not the StaticJavaParser singleton: this is called concurrently
  // from RepoScorer's per-transaction worker pool, and StaticJavaParser is process-global state.
  private static final ThreadLocal<JavaParser> PARSER =
      ThreadLocal.withInitial(
          () -> {
            ParserConfiguration configuration = new ParserConfiguration();
            // Validator pass removed, JAVA_21 kept (yield lexing); see ParserSupport.
            ParserSupport.withoutValidation(configuration);
            // No token stream: nothing downstream reads tokens (MemberDiffer canonicalises via
            // the pretty printer, not LexicalPreservingPrinter), and on a 3.5k-file tree the
            // JavaToken/Range/Position objects were ~1 GB of the ~4 GB live heap.
            configuration.setStoreTokens(false);
            return new JavaParser(configuration);
          });

  private ClassSnapshotExtractor() {}

  /** Empty map (rather than throwing) if the revision does not parse — mirrors EntityExtractor. */
  public static Map<String, ClassSnapshot> extract(String path, byte[] source) {
    ParseResult<CompilationUnit> result =
        PARSER.get().parse(new String(source, StandardCharsets.UTF_8));
    if (result.getResult().isEmpty()) {
      System.err.println("Skipping unparsable revision of " + path + ": " + result.getProblems());
      return Map.of();
    }
    return extract(result.getResult().get());
  }

  /**
   * Same as {@link #extract(String, byte[])}, for a caller that already parsed this revision
   * (e.g. for symbol resolution) and would otherwise reparse identical bytes a second time.
   */
  public static Map<String, ClassSnapshot> extract(CompilationUnit cu) {
    String packagePrefix = cu.getPackageDeclaration().map(pd -> pd.getNameAsString() + ".").orElse("");
    Map<String, ClassSnapshot> snapshots = new LinkedHashMap<>();
    for (TypeDeclaration<?> type : cu.getTypes()) {
      visit(type, packagePrefix + type.getNameAsString(), snapshots);
    }
    return snapshots;
  }

  private static void visit(
      TypeDeclaration<?> type, String fqn, Map<String, ClassSnapshot> snapshots) {
    Map<MethodSignature, CallableDeclaration<?>> members = new LinkedHashMap<>();
    Map<String, ClassSnapshot.FieldSnapshot> fields = new LinkedHashMap<>();
    List<InitializerDeclaration> instanceInitializers = new ArrayList<>();
    List<InitializerDeclaration> staticInitializers = new ArrayList<>();

    for (BodyDeclaration<?> member : type.getMembers()) {
      if (member instanceof CallableDeclaration<?> callable) {
        members.put(signatureOf(callable), callable);
      } else if (member instanceof FieldDeclaration field) {
        boolean isStatic = field.isStatic();
        boolean isPublic = field.isPublic();
        boolean isProtected = field.isProtected();
        boolean isPrivate = field.isPrivate();
        for (VariableDeclarator declarator : field.getVariables()) {
          String initializer = declarator.getInitializer().map(Object::toString).orElse(null);
          fields.put(
              declarator.getNameAsString(),
              new ClassSnapshot.FieldSnapshot(
                  declarator.getNameAsString(),
                  isStatic,
                  initializer,
                  isPublic,
                  isProtected,
                  isPrivate,
                  declarator.getType().toString()));
        }
      } else if (member instanceof InitializerDeclaration initializer) {
        (initializer.isStatic() ? staticInitializers : instanceInitializers).add(initializer);
      } else if (member instanceof TypeDeclaration<?> nested) {
        visit(nested, fqn + "." + nested.getNameAsString(), snapshots);
      }
    }

    snapshots.put(
        fqn,
        new ClassSnapshot(
            fqn,
            members,
            fields,
            instanceInitializers,
            staticInitializers,
            extendsAndImplementsOf(type),
            (type instanceof ClassOrInterfaceDeclaration cid && cid.isInterface())
                || type instanceof AnnotationDeclaration,
            type instanceof EnumDeclaration enumDeclaration
                ? enumDeclaration.getEntries().stream().map(e -> e.getNameAsString()).toList()
                : List.of()));
  }

  /** Package-visible so {@link TypeHierarchyIndex} produces signatures that line up with these. */
  static MethodSignature signatureOf(CallableDeclaration<?> callable) {
    List<String> erasedParamTypes = new ArrayList<>();
    for (var parameter : callable.getParameters()) {
      String typeName = parameter.getType().toString();
      int genericStart = typeName.indexOf('<');
      erasedParamTypes.add(genericStart < 0 ? typeName : typeName.substring(0, genericStart));
    }
    return new MethodSignature(callable.getNameAsString(), erasedParamTypes);
  }

  private static List<String> extendsAndImplementsOf(TypeDeclaration<?> type) {
    List<String> names = new ArrayList<>();
    if (type instanceof ClassOrInterfaceDeclaration cid) {
      addNames(names, cid.getExtendedTypes());
      addNames(names, cid.getImplementedTypes());
    } else if (type instanceof EnumDeclaration ed) {
      addNames(names, ed.getImplementedTypes());
    } else if (type instanceof RecordDeclaration rd) {
      addNames(names, rd.getImplementedTypes());
    }
    return names;
  }

  private static void addNames(List<String> names, NodeList<?> types) {
    for (Object t : types) {
      names.add(t.toString());
    }
  }
}
