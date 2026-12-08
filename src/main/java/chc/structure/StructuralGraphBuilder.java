package chc.structure;

import chc.conceptual.ConceptualCouplingCalculator;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.stmt.Statement;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.ReferenceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.TypeParameter;
import com.github.javaparser.resolution.declarations.ResolvedAnnotationDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedFieldDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedValueDeclaration;
import com.github.javaparser.resolution.types.ResolvedType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Walks a project's source tree with JavaParser + SymbolSolver and computes, per ordered
 * (client, server) in-project class pair: {@code uses()}, the used-API surface, the
 * implementation-access ratio, and the structural components (Hitz &amp; Montazeri Table 6, CDBC).
 *
 * <p><b>Table-6 simplification:</b> Table 6 assigns weight {@code n} (the client's method count) to
 * three relationship kinds (instance-variable type, superclass, and static/"global" field or method
 * access) and weight {@code j} (count of distinct client methods) to two lighter kinds
 * (local-variable type and parameter type). Rather than classifying every individual access site's
 * interface-vs-implementation kind (which the full model requires), this pass buckets by
 * relationship kind directly: the three {@code n}-weighted kinds are treated as implementation-level
 * coupling (they expose or depend on {@code s}'s internals or identity), and the two
 * {@code j}-weighted kinds as interface-level (calling through a declared local or parameter type).
 * This is an approximation; the exact per-site classification can be added later if it is needed.
 *
 * <p><b>Call-site simplification:</b> {@code CM(c,s)} and {@code ICP(c,s)} count exactly one resolved
 * target per call site: whatever {@code MethodCallExpr.resolve()} already returns (the same
 * resolution the used-API method-call loop uses). They do not enumerate Briand's full
 * polymorphic-invoked-methods set of every dynamic-dispatch candidate in the receiver's subclass
 * hierarchy. That is scoped out for the same reason as the Table-6 bucketing: it would need a
 * per-site model this pass does not build.
 */
public final class StructuralGraphBuilder {

  private static final String GIT_DIR_SEGMENT =
      java.io.File.separator + ".git" + java.io.File.separator;

  public List<PairMetrics> build(Path projectRoot) throws IOException {
    return build(projectRoot, false);
  }

  /**
   * Includes resolved Java type and method-reference sites for replay candidate discovery.
   * The extra pairs carry CoCC and leave the audit's used-API edges intact for IDC.
   */
  public List<PairMetrics> buildForReplay(Path projectRoot) throws IOException {
    return build(projectRoot, true);
  }

  private List<PairMetrics> build(Path projectRoot, boolean replay) throws IOException {
    try {
      return buildPairs(projectRoot, replay);
    } finally {
      TypeSolvers.releaseFacadeCache();
    }
  }

  private List<PairMetrics> buildPairs(Path projectRoot, boolean replay) throws IOException {
    long tStart = System.nanoTime();
    List<Path> discovered = javaFilesUnder(projectRoot);
    List<Path> files = replay ? discovered.stream().sorted().toList() : discovered;

    // Parse every file exactly once, in parallel, with a per-file JavaParser (the parser object
    // is not thread-safe; the configuration and its symbol solver are shared, and the resolver
    // must be attached at parse time for c.resolve() to work later). The units then become the
    // symbol solver's own type universe via ParsedTypeSolver — no JavaParserTypeSolver
    // re-parsing the same files behind our back — and are handed to CoCC below instead of
    // TermExtractor reading them from disk a third time. Types outside the analysis scope but
    // inside its source roots still resolve through a lazy directory fallback, exactly as
    // before; see OutOfScopeTypeSolver.
    ParsedTypeSolver projectTypes = new ParsedTypeSolver();
    ParserConfiguration configuration =
        TypeSolvers.configurationFor(projectTypes, ProjectSourceRoots.discover(projectRoot));
    @SuppressWarnings("unchecked")
    ParseResult<CompilationUnit>[] results = new ParseResult[files.size()];
    IntStream.range(0, files.size())
        .parallel()
        .forEach(i -> results[i] = parseQuietly(new JavaParser(configuration), files.get(i)));
    // The graph only trusts clean parses; CoCC (like TermExtractor always did) also takes a
    // unit that parsed with problems — so the two lists can differ on a broken file.
    List<CompilationUnit> parsed = new ArrayList<>();
    List<CompilationUnit> termUnits = new ArrayList<>();
    for (ParseResult<CompilationUnit> result : results) {
      if (result == null) {
        continue;
      }
      result.getResult().ifPresent(termUnits::add);
      if (result.isSuccessful() && result.getResult().isPresent()) {
        parsed.add(result.getResult().get());
      }
    }
    projectTypes.registerAll(parsed);
    long tParsed = System.nanoTime();

    // Resolution is the expensive part (symbol-solver walks) and is read-only over the shared
    // units, so it runs in parallel; each file yields an ordered list of mutations that are then
    // replayed sequentially in file order, so the pair/supertype/interface-size maps fill in
    // exactly the order the old single-threaded loop produced — and the report stays
    // byte-identical.
    @SuppressWarnings("unchecked")
    List<Consumer<Ctx>>[] opsByFile = new List[parsed.size()];
    @SuppressWarnings("unchecked")
    Set<PairKey>[] replayReferences = replay ? new Set[parsed.size()] : null;
    IntStream.range(0, parsed.size())
        .parallel()
        .forEach(
            i -> {
              List<Consumer<Ctx>> ops = new ArrayList<>();
              for (ClassOrInterfaceDeclaration c : parsed.get(i).findAll(ClassOrInterfaceDeclaration.class)) {
                visit(c, ops);
              }
              opsByFile[i] = ops;
              if (replay) {
                replayReferences[i] = replayReferences(parsed.get(i));
              }
            });
    long tResolved = System.nanoTime();
    Ctx ctx = new Ctx(new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>());
    for (List<Consumer<Ctx>> ops : opsByFile) {
      for (Consumer<Ctx> op : ops) {
        op.accept(ctx);
      }
    }

    // History only ever sees top-level types (EntityExtractor is D'Ambros's inner-class filter),
    // so a pair with a nested endpoint can never co-change: it was a guaranteed negative in every
    // AUC, a free correct answer for any metric that is also zero on it (cocc was, through
    // TermExtractor's naming), and a guaranteed miss in every ranking. Such pairs are dropped here,
    // once, so structure and history share one granularity. A nested client's calls and field
    // accesses are not lost: findAll above is recursive, so the enclosing top-level class already
    // counts them.
    Set<String> nested = nestedTypeFqns(parsed);
    List<PairKey> nestedReferences = replay ? ctx.pairs().keySet().stream()
        .filter(key -> nested.contains(key.client()) || nested.contains(key.server()))
        .toList() : List.of();
    ctx.pairs()
        .keySet()
        .removeIf(key -> nested.contains(key.client()) || nested.contains(key.server()));

    tagRelationshipKinds(ctx.pairs(), ctx.directSupertypes());
    tagInstabilityFactors(ctx.pairs(), ctx.interfaceSizeByFqn());
    if (replay) {
      nestedReferences.forEach(key -> ctx.pairs().computeIfAbsent(key, PairMetrics::new));
      for (Set<PairKey> references : replayReferences) {
        references.forEach(key -> ctx.pairs().computeIfAbsent(key, PairMetrics::new));
      }
    }
    long tPre = System.nanoTime();
    tagConceptualCoupling(ctx.pairs(), termUnits);
    if (System.getProperty("chc.timing") != null) {
      System.err.printf("[chc-timing] graph cocc %.1fs%n", (System.nanoTime() - tPre) / 1e9);
    }
    if (System.getProperty("chc.timing") != null) {
      long tEnd = System.nanoTime();
      System.err.printf(
          "[chc-timing] graph parse %.1fs resolve %.1fs replay+tag %.1fs (%d files)%n",
          (tParsed - tStart) / 1e9, (tResolved - tParsed) / 1e9, (tEnd - tResolved) / 1e9, files.size());
    }
    return List.copyOf(ctx.pairs().values());
  }

  private Set<PairKey> replayReferences(CompilationUnit unit) {
    Set<PairKey> references = new LinkedHashSet<>();
    for (ClassOrInterfaceType type : unit.findAll(ClassOrInterfaceType.class)) {
      enclosingType(type).ifPresent(client ->
          resolveServerFqn(type, client).ifPresent(server -> references.add(new PairKey(client, server))));
    }
    for (MethodReferenceExpr reference : unit.findAll(MethodReferenceExpr.class)) {
      enclosingType(reference).ifPresent(client -> {
        try {
          ResolvedReferenceTypeDeclaration server = reference.resolve().declaringType();
          String serverFqn = server.getQualifiedName();
          if (!client.equals(serverFqn) && server.toAst().isPresent()) {
            references.add(new PairKey(client, serverFqn));
          }
        } catch (RuntimeException ignored) {
          // Unresolved references have no known server in this snapshot.
        }
      });
    }
    return references;
  }

  private Optional<String> enclosingType(com.github.javaparser.ast.Node node) {
    return node.findAncestor(TypeDeclaration.class).flatMap(TypeDeclaration::getFullyQualifiedName);
  }

  /** Dotted FQNs ({@code pkg.Outer.Inner}) of every named nested type in the parsed units. */
  private static Set<String> nestedTypeFqns(List<CompilationUnit> units) {
    Set<String> nested = new HashSet<>();
    for (CompilationUnit unit : units) {
      String prefix = unit.getPackageDeclaration().map(p -> p.getNameAsString() + ".").orElse("");
      for (TypeDeclaration<?> type : unit.getTypes()) {
        collectNested(type, prefix + type.getNameAsString(), nested);
      }
    }
    return nested;
  }

  private static void collectNested(
      TypeDeclaration<?> type, String fqn, Set<String> nested) {
    for (BodyDeclaration<?> member : type.getMembers()) {
      if (member instanceof TypeDeclaration<?> inner) {
        String innerFqn = fqn + "." + inner.getNameAsString();
        nested.add(innerFqn);
        collectNested(inner, innerFqn, nested);
      }
    }
  }

  /** The three maps {@link #visit} fills — written only on the replay thread, in file order. */
  private record Ctx(
      Map<PairKey, PairMetrics> pairs,
      Map<String, Set<String>> directSupertypes,
      Map<String, Integer> interfaceSizeByFqn) {

    PairMetrics pairFor(String client, String server, int n) {
      PairMetrics pair = pairs.computeIfAbsent(new PairKey(client, server), PairMetrics::new);
      pair.setClientMethodCount(n);
      return pair;
    }
  }

  private List<Path> javaFilesUnder(Path root) throws IOException {
    try (Stream<Path> walk = Files.walk(root)) {
      return walk.filter(p -> !p.toString().contains(GIT_DIR_SEGMENT))
          .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .filter(p -> p.toString().endsWith(".java"))
          .toList();
    }
  }

  /** {@code null} if unreadable; a result with problems is reported but still returned. */
  private ParseResult<CompilationUnit> parseQuietly(JavaParser parser, Path file) {
    try {
      ParseResult<CompilationUnit> result = parser.parse(file);
      if (!result.isSuccessful() || result.getResult().isEmpty()) {
        System.err.println("Skipping unparsable file " + file + ": " + result.getProblems());
      }
      return result;
    } catch (IOException e) {
      System.err.println("Skipping unreadable file " + file + ": " + e.getMessage());
      return null;
    }
  }

  /**
   * Resolves everything {@code c} depends on and records the resulting mutations on {@code ops},
   * in the exact order the original single-threaded implementation applied them. Nothing here
   * touches shared state; {@link #build} replays {@code ops} sequentially.
   */
  private void visit(ClassOrInterfaceDeclaration c, List<Consumer<Ctx>> ops) {
    String clientFqn;
    try {
      ResolvedReferenceTypeDeclaration resolved = c.resolve();
      if (resolved.toAst().isEmpty()) {
        return;
      }
      clientFqn = resolved.getQualifiedName();
    } catch (RuntimeException e) {
      return;
    }

    int n = c.getMethods().size() + c.getConstructors().size();
    int interfaceSize = interfaceSizeOf(c);
    ops.add(ctx -> ctx.interfaceSizeByFqn().put(clientFqn, interfaceSize));

    for (ClassOrInterfaceType extended : c.getExtendedTypes()) {
      resolveServerFqn(extended, clientFqn)
          .ifPresent(
              s ->
                  ops.add(
                      ctx -> {
                        PairMetrics pair = ctx.pairFor(clientFqn, s, n);
                        pair.recordMemberAccess(new UsedApiMember.TypeLevel(s, "extends"), true);
                        pair.addStructuralWeight(n, true);
                        pair.recordDependencyKind(DependencyKind.INHERITANCE);
                        ctx.directSupertypes().computeIfAbsent(clientFqn, k -> new LinkedHashSet<>()).add(s);
                      }));
    }
    for (ClassOrInterfaceType implemented : c.getImplementedTypes()) {
      resolveServerFqn(implemented, clientFqn)
          .ifPresent(
              s ->
                  ops.add(
                      ctx -> {
                        PairMetrics pair = ctx.pairFor(clientFqn, s, n);
                        pair.recordMemberAccess(new UsedApiMember.TypeLevel(s, "implements"), false);
                        pair.addStructuralWeight(n, false);
                        pair.recordDependencyKind(DependencyKind.INTERFACE_IMPL);
                        ctx.directSupertypes().computeIfAbsent(clientFqn, k -> new LinkedHashSet<>()).add(s);
                      }));
    }

    for (FieldDeclaration field : c.getFields()) {
      for (VariableDeclarator variable : field.getVariables()) {
        String fieldName = variable.getNameAsString();
        resolveServerFqn(variable.getType(), clientFqn)
            .ifPresent(
                s ->
                    ops.add(
                        ctx -> {
                          PairMetrics pair = ctx.pairFor(clientFqn, s, n);
                          pair.recordMemberAccess(new UsedApiMember.TypeLevel(s, "field:" + fieldName), true);
                          pair.addStructuralWeight(n, true);
                          pair.recordDependencyKind(DependencyKind.FIELD_TYPE);
                          pair.recordDeclaredAttributeType();
                        }));
      }
      for (AnnotationExpr annotation : field.getAnnotations()) {
        recordAnnotationDependency(annotation, clientFqn, ops, n);
      }
    }

    for (CallableDeclaration<?> callable : allCallables(c)) {
      Set<String> touchedThisMethod = new LinkedHashSet<>();
      for (var parameter : callable.getParameters()) {
        resolveServerFqn(parameter.getType(), clientFqn).ifPresent(touchedThisMethod::add);
      }
      for (VariableDeclarator local : callable.findAll(VariableDeclarator.class)) {
        resolveServerFqn(local.getType(), clientFqn).ifPresent(touchedThisMethod::add);
      }
      String callableSignature = callable.getSignature().toString();
      for (String s : touchedThisMethod) {
        ops.add(
            ctx -> {
              PairMetrics pair = ctx.pairFor(clientFqn, s, n);
              pair.recordMemberAccess(new UsedApiMember.TypeLevel(s, "param:" + callableSignature), false);
              pair.addStructuralWeight(1, false);
            });
      }

      // Dependency-kind tagging only — deliberately separate from the merged
      // param+local loop above so the existing counts stay untouched.
      for (Parameter parameter : callable.getParameters()) {
        resolveServerFqn(parameter.getType(), clientFqn)
            .ifPresent(s -> recordKind(ops, clientFqn, s, n, DependencyKind.PARAM_TYPE));
        for (AnnotationExpr annotation : parameter.getAnnotations()) {
          recordAnnotationDependency(annotation, clientFqn, ops, n);
        }
      }
      for (VariableDeclarator local : callable.findAll(VariableDeclarator.class)) {
        resolveServerFqn(local.getType(), clientFqn)
            .ifPresent(s -> recordKind(ops, clientFqn, s, n, DependencyKind.LOCAL_VAR));
      }
      if (callable instanceof MethodDeclaration method) {
        resolveServerFqn(method.getType(), clientFqn)
            .ifPresent(s -> recordKind(ops, clientFqn, s, n, DependencyKind.RETURN_TYPE));
      }
      for (ReferenceType thrown : callable.getThrownExceptions()) {
        resolveServerFqn(thrown, clientFqn)
            .ifPresent(s -> recordKind(ops, clientFqn, s, n, DependencyKind.THROWS));
      }
      for (AnnotationExpr annotation : callable.getAnnotations()) {
        recordAnnotationDependency(annotation, clientFqn, ops, n);
      }
      for (TypeParameter typeParameter : callable.getTypeParameters()) {
        for (ClassOrInterfaceType bound : typeParameter.getTypeBound()) {
          resolveServerFqn(bound, clientFqn)
              .ifPresent(s -> recordKind(ops, clientFqn, s, n, DependencyKind.GENERIC_BOUND));
        }
      }
    }

    for (AnnotationExpr annotation : c.getAnnotations()) {
      recordAnnotationDependency(annotation, clientFqn, ops, n);
    }
    for (TypeParameter typeParameter : c.getTypeParameters()) {
      for (ClassOrInterfaceType bound : typeParameter.getTypeBound()) {
        resolveServerFqn(bound, clientFqn)
            .ifPresent(s -> recordKind(ops, clientFqn, s, n, DependencyKind.GENERIC_BOUND));
      }
    }

    Map<PairKey, Set<Statement>> sendStatementsByPair = new LinkedHashMap<>();
    for (MethodCallExpr call : c.findAll(MethodCallExpr.class)) {
      resolveMethodDeclaringType(call, clientFqn)
          .ifPresent(
              resolvedMethod -> {
                String s = resolvedMethod.declaringType().getQualifiedName();
                String callName = call.getNameAsString();
                boolean isStatic = resolvedMethod.isStatic();
                int params = resolvedMethod.getNumberOfParams();
                MethodSitePair site =
                    new MethodSitePair(callerSignatureOf(call), resolvedMethod.getQualifiedSignature());
                ops.add(
                    ctx -> {
                      PairMetrics pair = ctx.pairFor(clientFqn, s, n);
                      pair.recordMemberAccess(new UsedApiMember.MethodLevel(s, callName), false);
                      if (isStatic) {
                        pair.addStructuralWeight(n, false);
                      }
                      pair.recordMethodInvocation(params);
                      pair.recordMethodSitePair(site);
                    });
                call.findAncestor(Statement.class)
                    .ifPresent(
                        stmt ->
                            sendStatementsByPair
                                .computeIfAbsent(
                                    new PairKey(clientFqn, s),
                                    k -> Collections.newSetFromMap(new IdentityHashMap<>()))
                                .add(stmt));
              });
    }
    sendStatementsByPair.forEach(
        (pairKey, statements) -> {
          int count = statements.size();
          ops.add(ctx -> ctx.pairs().get(pairKey).addSendStatementCount(count));
        });

    for (FieldAccessExpr access : c.findAll(FieldAccessExpr.class)) {
      resolveFieldDeclaringType(access, clientFqn)
          .ifPresent(
              resolvedField -> {
                String s = resolvedField.declaringType().getQualifiedName();
                String fieldName = access.getNameAsString();
                boolean isStatic = resolvedField.isStatic();
                ops.add(
                    ctx -> {
                      PairMetrics pair = ctx.pairFor(clientFqn, s, n);
                      pair.recordMemberAccess(new UsedApiMember.FieldLevel(s, fieldName), true);
                      if (isStatic) {
                        pair.addStructuralWeight(n, true);
                      }
                      pair.recordAttributeReference();
                    });
              });
    }
  }

  private static void recordKind(
      List<Consumer<Ctx>> ops, String client, String server, int n, DependencyKind kind) {
    ops.add(ctx -> ctx.pairFor(client, server, n).recordDependencyKind(kind));
  }

  private static final String NO_ENCLOSING_CALLABLE = "<no-enclosing-callable>";

  private String callerSignatureOf(MethodCallExpr call) {
    return call.findAncestor(CallableDeclaration.class)
        .map(callable -> callable.getSignature().asString())
        .orElse(NO_ENCLOSING_CALLABLE);
  }

  private List<CallableDeclaration<?>> allCallables(ClassOrInterfaceDeclaration c) {
    List<CallableDeclaration<?>> callables = new ArrayList<>(c.getMethods());
    callables.addAll(c.getConstructors());
    return callables;
  }

  /** Input to the interface-size measure: count of {@code c}'s own declared public+protected methods/ctors/fields. */
  private int interfaceSizeOf(ClassOrInterfaceDeclaration c) {
    int size = 0;
    for (var method : c.getMethods()) {
      if (method.isPublic() || method.isProtected()) {
        size++;
      }
    }
    for (var constructor : c.getConstructors()) {
      if (constructor.isPublic() || constructor.isProtected()) {
        size++;
      }
    }
    for (FieldDeclaration field : c.getFields()) {
      if (field.isPublic() || field.isProtected()) {
        size += field.getVariables().size();
      }
    }
    return size;
  }

  /** {@code IF(c,s) = |UAS(c,s)| / interfaceSize(s)}, 0.0 when {@code s} is unknown. */
  private void tagInstabilityFactors(
      Map<PairKey, PairMetrics> pairs, Map<String, Integer> interfaceSizeByFqn) {
    for (PairMetrics pair : pairs.values()) {
      Integer serverInterfaceSize = interfaceSizeByFqn.get(pair.key().server());
      double instabilityFactor =
          (serverInterfaceSize == null || serverInterfaceSize == 0)
              ? 0.0
              : (double) pair.usedApiSurface().size() / serverInterfaceSize;
      pair.setInstabilityFactor(instabilityFactor);
    }
  }

  /** Tags CoCC — cosine similarity of TF-IDF vectors from identifiers and comments. */
  private void tagConceptualCoupling(Map<PairKey, PairMetrics> pairs, List<CompilationUnit> units) {
    Set<ConceptualCouplingCalculator.PairFqn> wantedPairs = new LinkedHashSet<>();
    for (PairKey key : pairs.keySet()) {
      wantedPairs.add(new ConceptualCouplingCalculator.PairFqn(key.client(), key.server()));
    }
    var coccMap = ConceptualCouplingCalculator.compute(units, wantedPairs);
    for (PairMetrics pair : pairs.values()) {
      PairKey key = pair.key();
      Double value = coccMap.get(new ConceptualCouplingCalculator.PairFqn(key.client(), key.server()));
      pair.setCocc(value != null ? value : 0.0);
    }
  }

  private void tagRelationshipKinds(
      Map<PairKey, PairMetrics> pairs, Map<String, Set<String>> directSupertypes) {
    Map<String, Set<String>> transitiveAncestors = new LinkedHashMap<>();
    for (String client : directSupertypes.keySet()) {
      transitiveAncestors.put(client, transitiveAncestorsOf(client, directSupertypes));
    }
    for (PairMetrics pair : pairs.values()) {
      PairKey key = pair.key();
      boolean isAncestor =
          transitiveAncestors.getOrDefault(key.client(), Set.of()).contains(key.server());
      pair.setRelationshipKind(isAncestor ? RelationshipKind.ANCESTOR : RelationshipKind.OTHER);
    }
  }

  private Set<String> transitiveAncestorsOf(
      String client, Map<String, Set<String>> directSupertypes) {
    Set<String> closure = new LinkedHashSet<>();
    Deque<String> toVisit = new ArrayDeque<>(directSupertypes.getOrDefault(client, Set.of()));
    while (!toVisit.isEmpty()) {
      String candidate = toVisit.pop();
      if (closure.add(candidate)) {
        toVisit.addAll(directSupertypes.getOrDefault(candidate, Set.of()));
      }
    }
    return closure;
  }

  private Optional<String> resolveServerFqn(Type type, String clientFqn) {
    if (!type.isClassOrInterfaceType()) {
      return Optional.empty();
    }
    try {
      ResolvedType resolved = type.asClassOrInterfaceType().resolve();
      if (!resolved.isReferenceType()) {
        return Optional.empty();
      }
      Optional<ResolvedReferenceTypeDeclaration> declaration =
          resolved.asReferenceType().getTypeDeclaration();
      if (declaration.isEmpty() || declaration.get().toAst().isEmpty()) {
        return Optional.empty();
      }
      String fqn = declaration.get().getQualifiedName();
      return fqn.equals(clientFqn) ? Optional.empty() : Optional.of(fqn);
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private void recordAnnotationDependency(
      AnnotationExpr annotation, String clientFqn, List<Consumer<Ctx>> ops, int n) {
    resolveAnnotationServerFqn(annotation, clientFqn)
        .ifPresent(s -> recordKind(ops, clientFqn, s, n, DependencyKind.ANNOTATION));
  }

  private Optional<String> resolveAnnotationServerFqn(AnnotationExpr annotation, String clientFqn) {
    try {
      ResolvedAnnotationDeclaration resolved = annotation.resolve();
      if (resolved.toAst().isEmpty()) {
        return Optional.empty();
      }
      String fqn = resolved.getQualifiedName();
      return fqn.equals(clientFqn) ? Optional.empty() : Optional.of(fqn);
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private Optional<ResolvedMethodDeclaration> resolveMethodDeclaringType(
      MethodCallExpr call, String clientFqn) {
    try {
      ResolvedMethodDeclaration resolved = call.resolve();
      if (resolved.declaringType().toAst().isEmpty()) {
        return Optional.empty();
      }
      if (resolved.declaringType().getQualifiedName().equals(clientFqn)) {
        return Optional.empty();
      }
      return Optional.of(resolved);
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private Optional<ResolvedFieldDeclaration> resolveFieldDeclaringType(
      FieldAccessExpr access, String clientFqn) {
    try {
      ResolvedValueDeclaration resolved = access.resolve();
      if (!resolved.isField()) {
        return Optional.empty();
      }
      ResolvedFieldDeclaration field = resolved.asField();
      if (field.declaringType().toAst().isEmpty()) {
        return Optional.empty();
      }
      if (field.declaringType().getQualifiedName().equals(clientFqn)) {
        return Optional.empty();
      }
      return Optional.of(field);
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }
}
