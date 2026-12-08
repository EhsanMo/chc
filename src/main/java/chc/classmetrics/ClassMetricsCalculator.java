package chc.classmetrics;

import chc.structure.PairKey;
import chc.structure.PairMetrics;
import chc.structure.ProjectSourceRoots;
import chc.structure.RelationshipKind;
import chc.structure.TypeSolvers;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.DoStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.IfStmt;
import com.github.javaparser.ast.stmt.SwitchEntry;
import com.github.javaparser.ast.stmt.SwitchStmt;
import com.github.javaparser.ast.stmt.WhileStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Computes Chidamber &amp; Kemerer class-level metrics:
 * {@code CBO}/{@code CBO'}, {@code RFC}, {@code LCOM}, {@code WMC}/{@code NOC}/{@code DIT}.
 * Reported, not scored — see {@link ClassMetrics}.
 *
 * <p><b>CBO / CBO':</b> {@code CBO(c)} is the count of distinct in-project classes
 * coupled to {@code c} in either direction — derived from the already-computed pair graph
 * ({@link PairMetrics#uses()}), not a fresh AST pass, since {@link
 * chc.structure.StructuralGraphBuilder}'s own {@code toAst().isEmpty()} guards already
 * restrict every pair to in-project types. The catalogue names {@code CBO'} alongside
 * {@code CBO} without defining the distinction; this tool defines {@code CBO'(c)} as
 * {@code CBO(c)} with inheritance-classified pairs excluded (Briand/Basili-style
 * replications separate inheritance coupling from other coupling since it is already
 * captured by {@code NOC}/{@code DIT}) — a documented interpretation, not a verified
 * reproduction of a specific paper's formula.
 *
 * <p><b>RFC:</b> name-based proxy: {@code |M(c)| + |distinct call names invoked by
 * M(c)|}. Does not resolve callees to a declaring type, so it cannot distinguish two
 * differently-typed methods that share a name, and it counts calls to library/external
 * methods (which the pair graph cannot see at all) — deliberately, since CK's RFC counts
 * the full response set, not just in-project calls. Computed, reported, never scored.
 *
 * <p><b>LCOM:</b> Chidamber &amp; Kemerer's original LCOM1: for every method pair,
 * classify by whether they share a reference to one of {@code c}'s own declared fields
 * (matched by simple name against {@code this.f} / bare {@code f} references — same-class
 * field access does not need symbol resolution). {@code LCOM = max(0, |disjoint pairs| -
 * |sharing pairs|)}.
 *
 * <p><b>WMC / NOC / DIT:</b> {@code WMC(c)} = declared method count (unweighted —
 * McCabe-per-method complexity is out of scope). {@code NOC(c)} = count of classes directly
 * extending {@code c} (inheritance only, not {@code implements}). {@code DIT(c)} = 1 for a
 * class with no superclass or an unresolvable (external/library) superclass, else {@code 1
 * + DIT(superclass)}. It undercounts when the chain leaves the analyzed source set, since an
 * external ancestor's own superclass chain is invisible to this tool; this is a known limitation.
 *
 * <p><b>Ce / Ca / I, fan-in / fan-out:</b> {@code Ce(c)} (efferent) and {@code
 * Ca(c)} (afferent) are directed degree in the same pair graph CBO reads. {@code Ce} is the
 * fan-out and {@code Ca} the fan-in under this tool's class-granularity operationalization of
 * Martin's originally package-level metric, so one pair of counts serves both. {@code I(c) =
 * Ce/(Ce+Ca)}, {@code 0.0} when {@code Ce+Ca == 0} (no coupling at all, a defensible default,
 * though Martin's original formula leaves 0/0 undefined).
 *
 * <p><b>DLRE / DS / PDS:</b> The metric definitions name Yau &amp; Collofello, but the original
 * 1980 formula is pre-object-oriented ("logical relevance" between variables in structured
 * modules). It does not apply to a class-coupling graph without reinterpretation, and no
 * secondary source for the exact {@code DLRE}/{@code PDS} symbols used here was found. This tool
 * defines a structural proxy consistent with the metric's own description ("depth-1, pairwise,
 * non-transitive... worst-case capacity"): {@code PDS(c,s) = 1/(1+IF(c,s))} per pair
 * ({@link PairwiseDesignStability}, using the instability factor as the ripple fraction),
 * {@code DLRE_s = Σ IF(c,s)} summed over {@code s}'s direct clients, {@code DS_s =
 * 1/(1+DLRE_s)}. This is a stated interpretation, not a verified reproduction.
 *
 * <p><b>Abstractness:</b> a per-class classification ({@link Abstractness}), not Martin's
 * package-level ratio. The metric's own phrasing ("interface / abstract / concrete") describes a
 * category, not a fraction.
 *
 * <p><b>Public API surface:</b> count of {@code c}'s own declared {@code public} methods,
 * constructors, and fields. It is narrower than {@code interfaceSizeOf}, which also counts
 * {@code protected}, since "exported"/"public API" connotes full external visibility, not
 * inheritance-only visibility.
 */
public final class ClassMetricsCalculator {

  private static final String GIT_DIR_SEGMENT =
      java.io.File.separator + ".git" + java.io.File.separator;

  public List<ClassMetrics> build(Path projectRoot, List<PairMetrics> pairs) throws IOException {
    try {
      return buildMetrics(projectRoot, pairs);
    } finally {
      TypeSolvers.releaseFacadeCache();
    }
  }

  private List<ClassMetrics> buildMetrics(Path projectRoot, List<PairMetrics> pairs)
      throws IOException {
    List<Path> sourceRoots = ProjectSourceRoots.discover(projectRoot);
    ParserConfiguration configuration = TypeSolvers.configurationFor(sourceRoots);
    JavaParser parser = new JavaParser(configuration);

    Map<String, ClassFacts> factsByFqn = new LinkedHashMap<>();
    Map<String, Optional<String>> directSuperclassOf = new LinkedHashMap<>();
    for (Path file : javaFilesUnder(projectRoot)) {
      parseQuietly(parser, file)
          .ifPresent(
              cu ->
                  cu.findAll(ClassOrInterfaceDeclaration.class)
                      .forEach(c -> visit(c, factsByFqn, directSuperclassOf)));
    }

    Map<String, Integer> nocByFqn = countChildren(directSuperclassOf);
    Map<String, Integer> ditByFqn = new LinkedHashMap<>();
    for (String fqn : factsByFqn.keySet()) {
      ditByFqn.put(fqn, ditOf(fqn, directSuperclassOf, ditByFqn));
    }
    Map<String, Set<String>> cboCoupled = new LinkedHashMap<>();
    Map<String, Set<String>> cboPrimeCoupled = new LinkedHashMap<>();
    Map<String, Set<String>> efferent = new LinkedHashMap<>();
    Map<String, Set<String>> afferent = new LinkedHashMap<>();
    Map<String, Double> dlreByFqn = new LinkedHashMap<>();
    for (PairMetrics pair : pairs) {
      if (!pair.uses()) {
        continue;
      }
      PairKey key = pair.key();
      cboCoupled.computeIfAbsent(key.client(), k -> new LinkedHashSet<>()).add(key.server());
      cboCoupled.computeIfAbsent(key.server(), k -> new LinkedHashSet<>()).add(key.client());
      if (pair.relationshipKind() != RelationshipKind.ANCESTOR) {
        cboPrimeCoupled.computeIfAbsent(key.client(), k -> new LinkedHashSet<>()).add(key.server());
        cboPrimeCoupled.computeIfAbsent(key.server(), k -> new LinkedHashSet<>()).add(key.client());
      }
      efferent.computeIfAbsent(key.client(), k -> new LinkedHashSet<>()).add(key.server());
      afferent.computeIfAbsent(key.server(), k -> new LinkedHashSet<>()).add(key.client());
      dlreByFqn.merge(key.server(), pair.instabilityFactor(), Double::sum);
    }

    List<ClassMetrics> result = new ArrayList<>();
    for (Map.Entry<String, ClassFacts> entry : factsByFqn.entrySet()) {
      String fqn = entry.getKey();
      ClassFacts facts = entry.getValue();
      int ce = efferent.getOrDefault(fqn, Set.of()).size();
      int ca = afferent.getOrDefault(fqn, Set.of()).size();
      double instability = (ce + ca) == 0 ? 0.0 : (double) ce / (ce + ca);
      double dlre = dlreByFqn.getOrDefault(fqn, 0.0);
      double ds = 1.0 / (1.0 + dlre);
      double abstractnessOrdinal = facts.abstractness().ordinal();
      double d = Math.abs(abstractnessOrdinal + instability - 1.0);
      result.add(
          new ClassMetrics(
              fqn,
              cboCoupled.getOrDefault(fqn, Set.of()).size(),
              cboPrimeCoupled.getOrDefault(fqn, Set.of()).size(),
              facts.rfc(),
              facts.lcom(),
              facts.wmc,
              facts.wmc_cc,
              nocByFqn.getOrDefault(fqn, 0),
              ditByFqn.get(fqn),
              ce,
              ca,
              instability,
              dlre,
              ds,
              facts.abstractness(),
              facts.publicApiSurface(),
              d));
    }
    return result;
  }

  public List<PairwiseDesignStability> pairwiseDesignStability(List<PairMetrics> pairs) {
    List<PairwiseDesignStability> result = new ArrayList<>();
    for (PairMetrics pair : pairs) {
      if (!pair.uses()) {
        continue;
      }
      double pds = 1.0 / (1.0 + pair.instabilityFactor());
      result.add(new PairwiseDesignStability(pair.key().client(), pair.key().server(), pds));
    }
    return result;
  }

  private List<Path> javaFilesUnder(Path root) throws IOException {
    try (Stream<Path> walk = Files.walk(root)) {
      return walk.filter(p -> !p.toString().contains(GIT_DIR_SEGMENT))
          .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .filter(p -> p.toString().endsWith(".java"))
          .toList();
    }
  }

  private Optional<CompilationUnit> parseQuietly(JavaParser parser, Path file) {
    try {
      ParseResult<CompilationUnit> result = parser.parse(file);
      if (!result.isSuccessful() || result.getResult().isEmpty()) {
        return Optional.empty();
      }
      return result.getResult();
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  private void visit(
      ClassOrInterfaceDeclaration c,
      Map<String, ClassFacts> factsByFqn,
      Map<String, Optional<String>> directSuperclassOf) {
    String fqn;
    try {
      ResolvedReferenceTypeDeclaration resolved = c.resolve();
      if (resolved.toAst().isEmpty()) {
        return;
      }
      fqn = resolved.getQualifiedName();
    } catch (RuntimeException e) {
      return;
    }

    Set<String> ownFieldNames = new LinkedHashSet<>();
    for (FieldDeclaration field : c.getFields()) {
      for (VariableDeclarator variable : field.getVariables()) {
        ownFieldNames.add(variable.getNameAsString());
      }
    }

    List<Set<String>> fieldRefsByMethod = new ArrayList<>();
    Set<String> calledNames = new LinkedHashSet<>();
    int wmcCc = 0;
    for (MethodDeclaration method : c.getMethods()) {
      wmcCc += cyclomaticComplexity(method);
      Set<String> referenced = new LinkedHashSet<>();
      for (NameExpr name : method.findAll(NameExpr.class)) {
        if (ownFieldNames.contains(name.getNameAsString())) {
          referenced.add(name.getNameAsString());
        }
      }
      for (FieldAccessExpr access : method.findAll(FieldAccessExpr.class)) {
        if (access.getScope().isThisExpr() && ownFieldNames.contains(access.getNameAsString())) {
          referenced.add(access.getNameAsString());
        }
      }
      fieldRefsByMethod.add(referenced);
      for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
        calledNames.add(call.getNameAsString());
      }
    }

    Abstractness abstractness =
        c.isInterface()
            ? Abstractness.INTERFACE
            : c.isAbstract() ? Abstractness.ABSTRACT : Abstractness.CONCRETE;
    int publicApiSurface = 0;
    for (MethodDeclaration method : c.getMethods()) {
      if (method.isPublic()) {
        publicApiSurface++;
      }
    }
    for (ConstructorDeclaration ctor : c.getConstructors()) {
      if (ctor.isPublic()) {
        publicApiSurface++;
      }
    }
    for (FieldDeclaration field : c.getFields()) {
      if (field.isPublic()) {
        publicApiSurface += field.getVariables().size();
      }
    }

    factsByFqn.put(
        fqn,
        new ClassFacts(
            c.getMethods().size(), wmcCc, fieldRefsByMethod, calledNames, abstractness, publicApiSurface));

    Optional<String> superclassFqn = Optional.empty();
    for (ClassOrInterfaceType extended : c.getExtendedTypes()) {
      superclassFqn = resolveInProjectFqn(extended);
      break;
    }
    directSuperclassOf.put(fqn, superclassFqn);
  }

  private Optional<String> resolveInProjectFqn(ClassOrInterfaceType type) {
    try {
      var resolved = type.resolve();
      if (!resolved.isReferenceType()) {
        return Optional.empty();
      }
      Optional<ResolvedReferenceTypeDeclaration> declaration =
          resolved.asReferenceType().getTypeDeclaration();
      if (declaration.isEmpty() || declaration.get().toAst().isEmpty()) {
        return Optional.empty();
      }
      return Optional.of(declaration.get().getQualifiedName());
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private Map<String, Integer> countChildren(Map<String, Optional<String>> directSuperclassOf) {
    Map<String, Integer> noc = new LinkedHashMap<>();
    for (Optional<String> superclass : directSuperclassOf.values()) {
      superclass.ifPresent(s -> noc.merge(s, 1, Integer::sum));
    }
    return noc;
  }

  private int ditOf(
      String fqn, Map<String, Optional<String>> directSuperclassOf, Map<String, Integer> memo) {
    Integer cached = memo.get(fqn);
    if (cached != null) {
      return cached;
    }
    Optional<String> superclass = directSuperclassOf.getOrDefault(fqn, Optional.empty());
    int dit = superclass.map(s -> 1 + ditOf(s, directSuperclassOf, memo)).orElse(1);
    memo.put(fqn, dit);
    return dit;
  }

  /**
   * McCabe cyclomatic complexity for a single method. CC = 1 + number of decision points
   * (if, for, while, do-while, case, catch, &&, ||, ?:).
   */
  private int cyclomaticComplexity(MethodDeclaration method) {
    int cc = 1;
    cc += method.findAll(IfStmt.class).size();
    cc += method.findAll(ForStmt.class).size();
    cc += method.findAll(ForEachStmt.class).size();
    cc += method.findAll(WhileStmt.class).size();
    cc += method.findAll(DoStmt.class).size();
    cc += method.findAll(CatchClause.class).size();
    cc += method.findAll(ConditionalExpr.class).size();
    cc += method.findAll(SwitchEntry.class).stream()
        .filter(e -> !e.getLabels().isEmpty())
        .count();
    cc += method.findAll(BinaryExpr.class).stream()
        .filter(e -> e.getOperator() == BinaryExpr.Operator.AND
            || e.getOperator() == BinaryExpr.Operator.OR)
        .count();
    return cc;
  }

  private record ClassFacts(
      int wmc,
      int wmc_cc,
      List<Set<String>> fieldRefsByMethod,
      Set<String> calledNames,
      Abstractness abstractness,
      int publicApiSurface) {

    int rfc() {
      return wmc + calledNames.size();
    }

    int lcom() {
      int disjoint = 0;
      int sharing = 0;
      for (int i = 0; i < fieldRefsByMethod.size(); i++) {
        for (int j = i + 1; j < fieldRefsByMethod.size(); j++) {
          Set<String> a = fieldRefsByMethod.get(i);
          Set<String> b = fieldRefsByMethod.get(j);
          boolean disjointPair = a.stream().noneMatch(b::contains);
          if (disjointPair) {
            disjoint++;
          } else {
            sharing++;
          }
        }
      }
      return Math.max(0, disjoint - sharing);
    }
  }
}
