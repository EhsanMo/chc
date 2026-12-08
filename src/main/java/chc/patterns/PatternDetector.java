package chc.patterns;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.ArrayAccessExpr;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.NullLiteralExpr;
import com.github.javaparser.ast.expr.SuperExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithParameters;
import com.github.javaparser.ast.nodeTypes.NodeWithTypeParameters;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.LocalClassDeclarationStmt;
import com.github.javaparser.ast.stmt.LocalRecordDeclarationStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.stmt.TryStmt;
import com.github.javaparser.ast.stmt.Statement;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.TypeParameter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Role-structure design-pattern detector. Parses every
 * production {@code .java} file under a project root and matches each pattern's role structure
 * over the project's own types: supertype, field-type, delegation and creation relations.
 *
 * <p><b>Standing rule:</b> identifier text may only tie-break between two structural matches.
 * It may never gate one. Renaming every project class <em>and method</em> must still detect the
 * same instances. JDK API names ({@code List}, {@code forEach}, {@code
 * computeIfAbsent}) are not project identifiers and may be matched.
 *
 * <p><b>Type resolution</b> follows Java's simple-name lookup order (JLS §6.4.1), restricted to
 * the types this run parsed, as {@code chc.changes.DispatchResolver} does: member types of the
 * class and its enclosing classes, declared or inherited from a supertype (JLS §8.5), then
 * single-type imports, the same package, on-demand imports; later segments of a qualified name
 * are member types, declared or inherited, of the type before them.
 * Type arguments are stripped ({@code Cmp<String>} is {@code Cmp}) and class type parameters
 * shadow everything. A name that resolves to no parsed type (JDK, third-party) is left out of the
 * project roles, so those roles hold project types only. The exception is EXTERNAL_ADAPTEE, which
 * names an imported type from outside the project (see ADAPTER).
 *
 * <p><b>Scope:</b> non-production source sets ({@code src/test}, {@code src/testFixtures},
 * {@code src/it}, {@code src/integrationTest}, {@code src/jmh}, {@code src/*Test}) and
 * non-production modules ({@code guava-tests}, Netty's {@code testsuite}, {@code example},
 * {@code microbench}; see {@link #isNonProductionSource}) are skipped: test doubles, examples
 * and benchmarks are not the design, and they inflated STRATEGY's subtype counts. Files are
 * walked in sorted order so a duplicate FQN resolves the same way on every machine (first
 * wins). Classes, interfaces, enums and records are visited at every nesting level. Anonymous
 * and local classes count as subtypes of what they extend, under a synthetic name ({@code
 * pkg.Outer$1}, {@code pkg.Outer$1Local}), but hold no role other than a concrete subtype, or,
 * for ADAPTER, the adapter itself.
 * Lambdas and method references are seen by BRIDGE only, as concrete implementors ({@code
 * pkg.Outer$lambda$1}); the other detectors do not see them.
 *
 * <p>Detects: SINGLETON, FACTORY_METHOD, TEMPLATE_METHOD, OBSERVER, DECORATOR, STRATEGY, FACADE,
 * ADAPTER, BRIDGE, FLYWEIGHT.
 */
public final class PatternDetector {

  private static final String GIT_DIR_SEGMENT =
      java.io.File.separator + ".git" + java.io.File.separator;

  /** JDK collection types an OBSERVER subject may hold its observers in (arrays also count). */
  private static final Set<String> COLLECTION_TYPES =
      Set.of(
          "Iterable", "Collection", "List", "Set", "Queue", "Deque", "ArrayList", "LinkedList",
          "HashSet", "LinkedHashSet", "TreeSet", "ArrayDeque", "CopyOnWriteArrayList",
          "CopyOnWriteArraySet", "ConcurrentLinkedQueue", "ConcurrentLinkedDeque");

  /** JDK {@code Collection}/{@code Deque}/{@code Vector} methods that insert their argument. */
  private static final Set<String> COLLECTION_INSERTS =
      Set.of("add", "addIfAbsent", "addFirst", "addLast", "offer", "push", "addElement");

  /** {@code src/<name>} directories holding non-production code (Maven/Gradle source sets). */
  private static final Set<String> NON_PRODUCTION_SOURCE_SETS =
      Set.of("test", "testFixtures", "it", "integrationTest", "jmh");

  /** Directory-name tokens (lower case) of non-production modules anywhere on the path. */
  private static final Set<String> NON_PRODUCTION_DIR_TOKENS =
      Set.of(
          "test", "tests", "testing", "testsuite", "testlib", "example", "examples", "benchmark",
          "benchmarks", "microbench", "jmh");

  /**
   * Bound on {@code Model.link}'s fixpoint; real hierarchies settle in 2–4 passes. Java forbids
   * the cyclic declarations an oscillation would need, so the bound is a guard, not a cut-off.
   */
  private static final int MAX_LINK_PASSES = 16;

  /**
   * How many same-class helper calls ADAPTER follows from a Target method. Three
   * covers the JDK's {@code StreamDecoder}: {@code read → lockedRead → implRead → readBytes}.
   */
  private static final int HELPER_DEPTH = 3;

  /** JDK API names of the exception classes a project exception type extends. */
  private static final Set<String> THROWABLE_TYPES =
      Set.of(
          "Throwable", "Exception", "RuntimeException", "Error", "IOException",
          "IllegalArgumentException", "IllegalStateException", "UnsupportedOperationException");

  /** JDK sub-packages of {@link #UTILITY_PACKAGES} whose types are services, not utilities. */
  private static final Set<String> LIBRARY_JDK_PACKAGES =
      Set.of("java.util.logging", "java.util.zip", "java.util.jar");

  /** JDK packages whose types are utilities, not an Adapter's adaptee (collections, boxes, ...). */
  private static final Set<String> UTILITY_PACKAGES =
      Set.of("java.lang", "java.util", "java.time", "java.math");

  private static final Set<String> MAP_TYPES =
      Set.of("Map", "ConcurrentMap", "HashMap", "ConcurrentHashMap", "LinkedHashMap", "TreeMap");

  /**
   * Instances plus, for the shield analysis, the classes that declare supertypes but none that resolve to a
   * project type ("external-only"). Read-only side information: it changes no detection.
   */
  public record Detection(
      List<PatternInstance> instances,
      Set<String> externalOnlySupertypes,
      int filesSeen,
      int filesParsed) {}

  public List<PatternInstance> detect(Path projectRoot) throws IOException {
    return detectWithContext(projectRoot).instances();
  }

  public Detection detectWithContext(Path projectRoot) throws IOException {
    Model model = new Model();
    JavaParser parser = newParser();
    List<Path> files = javaFilesUnder(projectRoot);
    int parsed = 0;
    for (Path file : files) {
      Optional<CompilationUnit> cu = parseQuietly(parser, file);
      if (cu.isPresent()) {
        parsed++;
        model.collect(cu.get());
      }
    }
    model.link();

    List<PatternInstance> results = new ArrayList<>();
    detectSingleton(model, results);
    detectFactoryMethod(model, results);
    detectTemplateMethod(model, results);
    detectObserver(model, results);
    detectDecorator(model, results);
    detectStrategy(model, results);
    detectFacade(model, results);
    detectAdapter(model, results);
    detectBridge(model, results);
    detectFlyweight(model, results);
    Set<String> externalOnly = new TreeSet<>();
    for (ClassInfo info : model.named()) {
      if (!info.declaredSupertypes.isEmpty() && info.supertypes.isEmpty()) {
        externalOnly.add(info.fqn);
      }
    }
    return new Detection(results, externalOnly, files.size(), parsed);
  }

  /**
   * All constructors private ∧ exactly one static field holding the instance — typed as the
   * class itself, or initialised with {@code new Self(...)} whatever its declared type ({@code
   * static final SelectStrategy INSTANCE = new DefaultSelectStrategy()}) — in the class or a
   * nested holder class ∧ exactly one {@code new Self(...)} anywhere in it. The last two separate
   * a singleton from a value class with constants or a static factory ({@code Money.ZERO},
   * {@code Money.of(...)}). An enum with exactly one constant is the enum singleton.
   */
  private void detectSingleton(Model model, List<PatternInstance> out) {
    for (ClassInfo info : model.named()) {
      boolean singleton;
      if (info.isEnum) {
        singleton = info.enumConstants == 1;
      } else {
        if (info.isInterface || info.constructors.isEmpty()) {
          continue;
        }
        if (!info.constructors.stream().allMatch(ConstructorDeclaration::isPrivate)) {
          continue;
        }
        long selfFields =
            model.named().stream()
                .filter(c -> c == info || c.fqn.startsWith(info.fqn + "."))
                .mapToLong(
                    c ->
                        c.fields.stream()
                            .filter(FieldDeclaration::isStatic)
                            .flatMap(f -> f.getVariables().stream())
                            .filter(
                                v ->
                                    info.fqn.equals(model.resolve(c, v.getType()))
                                        || v.getInitializer()
                                            .filter(i -> createsNamed(model, i, info.fqn))
                                            .isPresent())
                            .count())
                .sum();
        long selfCreations =
            info.node.findAll(ObjectCreationExpr.class).stream()
                .filter(e -> createsNamed(model, e, info.fqn))
                .count();
        singleton = selfFields == 1 && selfCreations == 1;
      }
      if (singleton) {
        out.add(
            new PatternInstance(
                PatternType.SINGLETON, Map.of(PatternRole.INSTANCE_HOLDER, Set.of(info.fqn))));
      }
    }
  }

  /** {@code e} is {@code new T(...)} without a class body, T resolving to {@code fqn}. */
  private static boolean createsNamed(Model model, Expression e, String fqn) {
    return e instanceof ObjectCreationExpr creation
        && creation.getAnonymousClassBody().isEmpty()
        && fqn.equals(model.resolve(model.owner(creation), creation.getType()));
  }

  /**
   * A non-static, non-private method whose declared return type is a project abstract class or
   * interface and which returns {@code new X(...)} for some subtype X of it. Static factories
   * are excluded: GoF's factory method is an overridable instance method.
   */
  private void detectFactoryMethod(Model model, List<PatternInstance> out) {
    for (ClassInfo info : model.named()) {
      for (MethodDeclaration m : info.methods) {
        if (m.isStatic() || m.isPrivate() || m.getBody().isEmpty()) {
          continue;
        }
        String product = model.resolve(info, m.getType());
        ClassInfo productInfo = product == null ? null : model.classes.get(product);
        if (productInfo == null || product.equals(info.fqn) || !productInfo.isAbstractType()) {
          continue;
        }
        Set<String> concrete = new LinkedHashSet<>();
        for (ReturnStmt r : ownNodes(m, ReturnStmt.class)) {
          if (r.getExpression().orElse(null) instanceof ObjectCreationExpr creation) {
            String created = model.createdType(creation);
            if (created != null && model.isSubtype(created, product)) {
              concrete.add(created);
            }
          }
        }
        if (!concrete.isEmpty()) {
          Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
          roles.put(PatternRole.CREATOR, Set.of(info.fqn));
          roles.put(PatternRole.PRODUCT, Set.of(product));
          roles.put(PatternRole.CONCRETE_PRODUCT, concrete);
          out.add(new PatternInstance(PatternType.FACTORY_METHOD, roles));
          break;
        }
      }
    }
  }

  /**
   * The {@code type} nodes in {@code m}'s body that are {@code m}'s own: not inside a local or
   * anonymous class within it, whose methods have their own {@code this}, and not inside a
   * lambda either (a {@code return} in a lambda returns from the lambda, not from {@code m}).
   */
  private static <T extends Node> List<T> ownNodes(MethodDeclaration m, Class<T> type) {
    return m.getBody().get().findAll(type).stream()
        .filter(
            n -> {
              Node p = n.getParentNode().orElse(null);
              while (p != null && !(p instanceof BodyDeclaration<?> || p instanceof LambdaExpr)) {
                p = p.getParentNode().orElse(null);
              }
              return p == m;
            })
        .toList();
  }

  /**
   * The calls in {@code m}'s body that invoke a name in {@code hookNames} and run on {@code m}'s
   * own {@code this} rather than on a nested anonymous or local class: an unqualified call inside
   * such a class still resolves outward, to {@code m}'s class, unless that nested class itself
   * declares a method of the same name, which shadows it (JLS §15.12.1) — a lambda never shadows,
   * {@code this} stays {@code m}'s regardless of nesting. An explicit {@code X.this.}-qualified
   * call names {@code X}'s instance directly: it counts only when {@code X} is {@code m}'s own
   * class, never otherwise (valid Java guarantees {@code X}, or a supertype of it, declares the
   * method, so there is nothing left to check). Checks only methods a nested class declares
   * itself, not ones it only inherits.
   */
  private static List<MethodCallExpr> ownHookCalls(MethodDeclaration m, Set<String> hookNames) {
    return m.getBody().get().findAll(MethodCallExpr.class).stream()
        .filter(call -> hookNames.contains(call.getNameAsString()))
        .filter(call -> !shadowedByNestedType(call, m))
        .toList();
  }

  /** Whether some anonymous or local class between {@code call} and {@code m} declares a method
   * named {@code call}'s, shadowing the one {@code m}'s own class would otherwise resolve to. */
  private static boolean shadowedByNestedType(MethodCallExpr call, MethodDeclaration m) {
    if (call.getScope().orElse(null) instanceof ThisExpr qualified && qualified.getTypeName().isPresent()) {
      // A qualified X.this.hook() is, by itself, a complete answer: it names X's own instance
      // directly, so it only counts when X is m's own class — any other X only compiles because
      // X (or a supertype of it) has the method, so it is always shadowed, walk or no walk.
      String declaringClass = m.findAncestor(TypeDeclaration.class).map(TypeDeclaration::getNameAsString).orElse(null);
      return !qualified.getTypeName().get().getIdentifier().equals(declaringClass);
    }
    String name = call.getNameAsString();
    Node child = call;
    for (Node p = call.getParentNode().orElse(null); p != null && p != m; child = p, p = p.getParentNode().orElse(null)) {
      NodeList<BodyDeclaration<?>> members =
          p instanceof ObjectCreationExpr oce && isAnonymousBodyMember(oce, child)
              ? oce.getAnonymousClassBody().get()
              : p instanceof TypeDeclaration<?> td ? td.getMembers() : null;
      if (members != null
          && members.stream()
              .anyMatch(bd -> bd instanceof MethodDeclaration md && md.getNameAsString().equals(name))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether {@code child} is one of {@code oce}'s own anonymous-class-body members, as opposed to
   * one of its constructor arguments, its scope or its type — an {@code ObjectCreationExpr}'s
   * body only shadows a call that is actually inside it.
   */
  private static boolean isAnonymousBodyMember(ObjectCreationExpr oce, Node child) {
    return oce.getAnonymousClassBody().map(body -> body.stream().anyMatch(bd -> bd == child)).orElse(false);
  }

  private void detectTemplateMethod(Model model, List<PatternInstance> out) {
    for (ClassInfo info : model.named()) {
      if (!info.isAbstract || info.isInterface) {
        continue;
      }
      Set<String> abstractMethodNames = new LinkedHashSet<>();
      for (MethodDeclaration m : info.methods) {
        if (m.isAbstract()) {
          abstractMethodNames.add(m.getNameAsString());
        }
      }
      if (abstractMethodNames.isEmpty()) {
        continue;
      }
      boolean hasTemplateMethod =
          info.methods.stream()
              .filter(m -> m.getBody().isPresent())
              .anyMatch(
                  m ->
                      ownHookCalls(m, abstractMethodNames).stream()
                          .anyMatch(call -> call.getScope().map(s -> s instanceof ThisExpr).orElse(true)));
      if (!hasTemplateMethod) {
        continue;
      }
      Set<String> subclasses = model.subtypes(info.fqn);
      boolean hasOverride =
          subclasses.stream()
              .map(model.classes::get)
              .anyMatch(
                  sub ->
                      sub.methods.stream()
                          .anyMatch(m -> abstractMethodNames.contains(m.getNameAsString())));
      if (hasOverride) {
        Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
        roles.put(PatternRole.ABSTRACT_TEMPLATE, Set.of(info.fqn));
        roles.put(PatternRole.CONCRETE_STEP, subclasses);
        out.add(new PatternInstance(PatternType.TEMPLATE_METHOD, roles));
      }
    }
  }

  /**
   * A collection (or array) field whose element type is a project interface, which the subject
   * (a) fills through a registration method — a non-private method that adds one of its own
   * parameters to the field ({@code f.add(l)}, {@code f.addIfAbsent(l)}, {@code f[i] = l}) — and
   * (b) iterates while invoking a method that interface declares on each element: {@code for (L
   * l : f) l.m()}, {@code f.forEach(l -> l.m())}, {@code f.forEach(L::m)}, {@code f.get(i).m()}
   * or {@code f[i].m()}. A subject that is itself a subtype of the element interface is a
   * Composite ({@code AndFileFilter} over {@code IOFileFilter}s), and a collection filled only
   * by the subject itself or its constructor is an Interpreter or rule list ({@code
   * FastDatePrinter}'s {@code Rule[]}); neither is reported. Concrete observers need not exist in
   * the project: a library's observer interface is implemented by its clients ({@code
   * FileAlterationListener}). No method of the subject is matched by name.
   */
  private void detectObserver(Model model, List<PatternInstance> out) {
    for (ClassInfo info : model.named()) {
      if (info.isInterface) {
        continue;
      }
      found:
      for (FieldDeclaration field : info.fields) {
        for (VariableDeclarator var : field.getVariables()) {
          String element = model.elementType(info, var.getType());
          ClassInfo elementInfo = element == null ? null : model.classes.get(element);
          if (elementInfo == null
              || !elementInfo.isInterface
              || model.transitiveSupertypes(info.fqn).contains(element)
              || !registers(info, var.getNameAsString())) {
            continue;
          }
          Set<String> concreteObservers = model.subtypes(element);
          Set<String> observerMethods = new LinkedHashSet<>();
          elementInfo.methods.forEach(m -> observerMethods.add(m.getNameAsString()));
          for (String sup : model.transitiveSupertypes(element)) {
            model.classes.get(sup).methods.forEach(m -> observerMethods.add(m.getNameAsString()));
          }
          if (iteratesInvoking(info, var.getNameAsString(), observerMethods)) {
            Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
            roles.put(PatternRole.SUBJECT, Set.of(info.fqn));
            roles.put(PatternRole.OBSERVER_IFACE, Set.of(element));
            roles.put(PatternRole.CONCRETE_OBSERVER, concreteObservers);
            out.add(new PatternInstance(PatternType.OBSERVER, roles));
            break found;
          }
        }
      }
    }
  }

  /**
   * Some non-private method of {@code info} stores one of its own parameters into {@code field}:
   * passes it to one of the JDK collection insertion methods called on the field, or assigns it
   * to an element of a field array.
   */
  private static boolean registers(ClassInfo info, String field) {
    for (MethodDeclaration m : info.methods) {
      if (m.isPrivate() || m.getBody().isEmpty() || m.getParameters().isEmpty()) {
        continue;
      }
      Set<String> params = new LinkedHashSet<>();
      m.getParameters().forEach(p -> params.add(p.getNameAsString()));
      Predicate<Expression> isParam =
          e -> e instanceof NameExpr n && params.contains(n.getNameAsString());
      for (MethodCallExpr call : m.getBody().get().findAll(MethodCallExpr.class)) {
        if (COLLECTION_INSERTS.contains(call.getNameAsString())
            && call.getScope().filter(s -> isFieldRef(s, field)).isPresent()
            && call.getArguments().stream().anyMatch(isParam)) {
          return true;
        }
      }
      for (AssignExpr assign : m.getBody().get().findAll(AssignExpr.class)) {
        if (assign.getTarget() instanceof ArrayAccessExpr access
            && isFieldRef(access.getName(), field)
            && isParam.test(assign.getValue())) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean iteratesInvoking(ClassInfo info, String field, Set<String> methods) {
    if (methods.isEmpty()) {
      return false;
    }
    for (MethodDeclaration m : info.methods) {
      if (m.getBody().isEmpty()) {
        continue;
      }
      for (ForEachStmt loop : m.getBody().get().findAll(ForEachStmt.class)) {
        if (isFieldRef(loop.getIterable(), field)
            && invokesOn(loop.getBody(), loop.getVariableDeclarator().getNameAsString(), methods)) {
          return true;
        }
      }
      for (MethodCallExpr call : m.getBody().get().findAll(MethodCallExpr.class)) {
        Expression scope = call.getScope().orElse(null);
        if (call.getNameAsString().equals("forEach") && scope != null && isFieldRef(scope, field)) {
          for (Expression arg : call.getArguments()) {
            if (arg instanceof MethodReferenceExpr ref && methods.contains(ref.getIdentifier())) {
              return true;
            }
            if (arg instanceof LambdaExpr lambda
                && lambda.getParameters().size() == 1
                && invokesOn(lambda.getBody(), lambda.getParameter(0).getNameAsString(), methods)) {
              return true;
            }
          }
        }
        if (methods.contains(call.getNameAsString())
            && (scope instanceof MethodCallExpr get
                    && get.getNameAsString().equals("get")
                    && get.getScope().filter(s -> isFieldRef(s, field)).isPresent()
                || scope instanceof ArrayAccessExpr access
                    && isFieldRef(access.getName(), field))) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean invokesOn(Node body, String variable, Set<String> methods) {
    return body.findAll(MethodCallExpr.class).stream()
        .anyMatch(
            c ->
                methods.contains(c.getNameAsString())
                    && c.getScope()
                        .filter(
                            s -> s instanceof NameExpr n && n.getNameAsString().equals(variable))
                        .isPresent());
  }

  /**
   * D has a project supertype C, direct or through an abstract decorator or base class ({@code
   * NotPredicate extends AbstractPredicate implements Predicate}) ∧ a field of type C ∧ some
   * method of D calls the method of the same name on that field (delegation under the same name).
   */
  private void detectDecorator(Model model, List<PatternInstance> out) {
    for (ClassInfo info : model.named()) {
      if (info.isInterface || info.supertypes.isEmpty()) {
        continue;
      }
      Set<String> wrapped = decoratedTypes(model, info);
      if (wrapped.isEmpty()) {
        continue;
      }
      Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
      roles.put(PatternRole.DECORATOR, Set.of(info.fqn));
      roles.put(PatternRole.COMPONENT, wrapped);
      out.add(new PatternInstance(PatternType.DECORATOR, roles));
    }
  }

  /** The supertypes of {@code info} one of its fields wraps, delegating under the same name. */
  private static Set<String> decoratedTypes(Model model, ClassInfo info) {
    Set<String> wrapped = new LinkedHashSet<>();
    for (FieldDeclaration field : info.fields) {
      for (VariableDeclarator var : field.getVariables()) {
        String type = model.resolve(info, var.getType());
        if (model.transitiveSupertypes(info.fqn).contains(type)
            && delegatesSameName(info, var.getNameAsString())) {
          wrapped.add(type);
        }
      }
    }
    return wrapped;
  }

  private static boolean delegatesSameName(ClassInfo info, String field) {
    for (MethodDeclaration m : info.methods) {
      if (m.getBody().isEmpty()) {
        continue;
      }
      for (MethodCallExpr call : m.getBody().get().findAll(MethodCallExpr.class)) {
        if (call.getNameAsString().equals(m.getNameAsString())
            && call.getScope().filter(s -> isFieldRef(s, field)).isPresent()) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * A field of project abstract/interface type S with ≥2 direct subtypes, S not among the
   * holder's own transitive supertypes (that is DECORATOR's shape), and the holder actually
   * invokes a method on the field.
   */
  private void detectStrategy(Model model, List<PatternInstance> out) {
    for (ClassInfo info : model.named()) {
      if (info.isInterface) {
        continue;
      }
      for (var entry : polymorphicFields(model, info).entrySet()) {
        Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
        roles.put(PatternRole.CONTEXT, Set.of(info.fqn));
        roles.put(PatternRole.STRATEGY_IFACE, Set.of(entry.getKey()));
        roles.put(PatternRole.CONCRETE_STRATEGY, entry.getValue());
        out.add(new PatternInstance(PatternType.STRATEGY, roles));
      }
    }
  }

  /**
   * STRATEGY's shape: each field type S of {@code holder} that is a project abstract class or
   * interface with ≥2 direct subtypes, is not a transitive supertype of the holder, and has a
   * method invoked on the field by the holder. Returns S → its subtypes, in field order.
   */
  private static Map<String, Set<String>> polymorphicFields(Model model, ClassInfo holder) {
    Set<String> transitiveSupers = model.transitiveSupertypes(holder.fqn);
    Map<String, Set<String>> result = new LinkedHashMap<>();
    for (FieldDeclaration field : holder.fields) {
      for (VariableDeclarator var : field.getVariables()) {
        String type = model.resolve(holder, var.getType());
        ClassInfo typeInfo = type == null ? null : model.classes.get(type);
        if (typeInfo == null || !typeInfo.isAbstractType() || transitiveSupers.contains(type)) {
          continue;
        }
        Set<String> subtypes = model.subtypes(type);
        if (subtypes.size() < 2 || result.containsKey(type)) {
          continue;
        }
        String name = var.getNameAsString();
        if (!callsOnField(holder, holder, name).isEmpty()) {
          result.put(type, subtypes);
        }
      }
    }
    return result;
  }

  /**
   * Martin's instability over project type references: Ce(f) = distinct project types f's own
   * declarations and bodies name, Ca(f) = project types whose own bodies name f. FACADE needs ≥5
   * public methods, Ce ≥ 5, I = Ce/(Ca+Ce) ≥ 0.8, and ≥⅔ of public methods with ≤2 statements
   * that forward to a field of another project type, ≥2 distinct such subsystem types in total.
   */
  private void detectFacade(Model model, List<PatternInstance> out) {
    Map<String, Set<String>> references = new LinkedHashMap<>();
    for (ClassInfo info : model.named()) {
      references.put(info.fqn, model.referencedTypes(info));
    }
    for (ClassInfo info : model.named()) {
      if (info.isInterface) {
        continue;
      }
      List<MethodDeclaration> publicMethods =
          info.methods.stream().filter(m -> m.isPublic() && !m.isAbstract()).toList();
      if (publicMethods.size() < 5) {
        continue;
      }
      int ce = references.get(info.fqn).size();
      long ca =
          references.entrySet().stream()
              .filter(e -> !e.getKey().equals(info.fqn) && e.getValue().contains(info.fqn))
              .count();
      if (ce < 5 || (double) ce / (ce + ca) < 0.8) {
        continue;
      }
      Map<String, String> subsystemFields = new LinkedHashMap<>();
      for (FieldDeclaration field : info.fields) {
        for (VariableDeclarator var : field.getVariables()) {
          String type = model.resolve(info, var.getType());
          if (type != null && !type.equals(info.fqn)) {
            subsystemFields.put(var.getNameAsString(), type);
          }
        }
      }
      Set<String> targets = new LinkedHashSet<>();
      long delegating = 0;
      for (MethodDeclaration m : publicMethods) {
        if (m.getBody().isEmpty()) {
          continue;
        }
        List<Statement> stmts = m.getBody().get().getStatements();
        if (stmts.isEmpty() || stmts.size() > 2) {
          continue;
        }
        Set<String> forwardedTo = new LinkedHashSet<>();
        for (Statement stmt : stmts) {
          Expression e =
              stmt instanceof ExpressionStmt es
                  ? es.getExpression()
                  : stmt instanceof ReturnStmt rs ? rs.getExpression().orElse(null) : null;
          if (e instanceof MethodCallExpr call && call.getScope().isPresent()) {
            Expression receiver = call.getScope().get();
            subsystemFields.forEach(
                (name, type) -> {
                  if (isFieldRef(receiver, name)) {
                    forwardedTo.add(type);
                  }
                });
          }
        }
        if (!forwardedTo.isEmpty()) {
          delegating++;
          targets.addAll(forwardedTo);
        }
      }
      if (delegating * 3 >= publicMethods.size() * 2L && targets.size() >= 2) {
        Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
        roles.put(PatternRole.FACADE, Set.of(info.fqn));
        roles.put(PatternRole.SUBSYSTEM, targets);
        out.add(new PatternInstance(PatternType.FACADE, roles));
      }
    }
  }

  /**
   * Adapter per the Wikipedia Adapter_pattern page: a class that implements a Target
   * interface in terms of an Adaptee whose interface the Target does not share. Required:
   *
   * <ul>
   *   <li>TARGET — a project interface or abstract class among the holder's transitive
   *       supertypes that declares a method. Library supertypes are never a Target: their
   *       methods are unknown here, and {@code Serializable}, {@code Runnable}, exceptions, ...
   *       are boilerplate, not a required interface.
   *   <li>Delegation — a non-static, non-private method declaring a Target method (same name and
   *       arity) calls a method on the adaptee, in strict mode ({@link #callsOnField}): scoped
   *       shadowing, no {@code java.lang.Object} methods. A call made from a same-class helper that
   *       a Target method reaches counts too, private helpers included (see {@link
   *       Model#targetReach}). Static fields do not count.
   *   <li>Object adapter — the adaptee is a non-static field of the holder or of a project
   *       superclass, a record component, a type parameter bounded by a project type, or (for an
   *       anonymous, local or inner class) a local, parameter or outer field it captures.
   *       ADAPTEE if the type is a
   *       project type; EXTERNAL_ADAPTEE ({@code java.util.logging.Logger}) if it is imported
   *       from outside the project, excluding {@link #UTILITY_PACKAGES}.
   *   <li>Class adapter — {@code extends Adaptee implements Target}: a Target method calls a
   *       method inherited from the project superclass Adaptee (bare, {@code this.} or {@code
   *       super.}), declared in neither the holder nor the Target.
   *   <li>Unrelated — the adaptee is not the holder or one of its supertypes, is not itself a
   *       Target or a subtype of one (a same-interface proxy), and is not a Strategy field
   *       (abstract or interface with ≥2 transitive concrete subtypes). A holder that is a
   *       DECORATOR is not an Adapter.
   *   <li>Translation — some reached call is not a same-name, same-arity pass-through of the
   *       method that contains it ({@link #translates}), and some reached call is a forwarding
   *       use ({@link #isForwardingUse}). Nested metadata queries and {@code request() {
   *       repo.request(x); }} are not adapters. A class adapter whose siblings also implement
   *       the same Target is a skeletal base, not an adaptee.
   * </ul>
   *
   * One {@link PatternInstance} per holder, covering every qualifying adaptee. A DI service
   * whose Target method calls a repository still matches: structurally it is an Adapter too.
   */
  private void detectAdapter(Model model, List<PatternInstance> out) {
    for (ClassInfo info : new ArrayList<>(model.classes.values())) {
      if (info.isInterface
          || model.isThrowable(info)
          || !decoratedTypes(model, info).isEmpty()) {
        continue;
      }
      Set<String> targets = model.targets(info);
      if (targets.isEmpty()) {
        continue;
      }
      AdapterEvidence evidence = new AdapterEvidence(model.targetReach(info, targets));
      for (FieldRef f : model.adapteeFields(info)) {
        evidence.add(
            model,
            info,
            targets,
            f.declaring(),
            f.variable().getType(),
            callsOnField(info, f.declaring(), f.variable().getNameAsString(), true));
      }
      if (info.owner != null) {
        capturedAdaptees(model, info, targets, evidence);
      }
      classAdapters(model, info, targets, evidence);
      if (evidence.adaptees.isEmpty() && evidence.externalAdaptees.isEmpty()) {
        continue;
      }
      Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
      roles.put(PatternRole.ADAPTER, Set.of(info.fqn));
      roles.put(PatternRole.TARGET, evidence.targets);
      roles.put(PatternRole.ADAPTEE, evidence.adaptees);
      roles.put(PatternRole.EXTERNAL_ADAPTEE, evidence.externalAdaptees);
      roles.values().removeIf(Set::isEmpty);
      out.add(new PatternInstance(PatternType.ADAPTER, roles));
    }
  }

  /** A non-static field-like declaration and the class that declares it. */
  private record FieldRef(ClassInfo declaring, VariableDeclarator variable) {}

  /** What {@link #detectAdapter} has found for one holder. */
  private static final class AdapterEvidence {
    final Set<String> targets = new LinkedHashSet<>();
    final Set<String> adaptees = new LinkedHashSet<>();
    final Set<String> externalAdaptees = new LinkedHashSet<>();
    /** The holder's Target methods and the helpers they reach, see {@link Model#targetReach}. */
    final Map<MethodDeclaration, Set<String>> reach;

    AdapterEvidence(Map<MethodDeclaration, Set<String>> reach) {
      this.reach = reach;
    }

    /**
     * {@code calls} are the strict calls on one candidate adaptee of type {@code type}, written
     * in {@code context}. Records the Targets of every call made from a Target method or a
     * helper one reaches.
     */
    /** How many transitive subtypes of {@code fqn} are concrete classes, enums or records. */
    private static int concreteSubtypes(Model model, String fqn) {
      int concrete = 0;
      for (String sub : model.transitiveSubtypes(fqn)) {
        if (!model.classes.get(sub).isAbstractType()) {
          concrete++;
        }
      }
      return concrete;
    }

    /**
     * The call is not a same-name, same-arity forward of the method that contains it. A helper
     * counts: {@code readBytes()} calling {@code in.read(...)} translates; {@code request(String)}
     * calling {@code repo.request(s)} does not.
     */
    private static boolean translates(MethodCallExpr call) {
      MethodDeclaration enclosing = call.findAncestor(MethodDeclaration.class).orElse(null);
      if (enclosing == null) {
        return false;
      }
      return !call.getNameAsString().equals(enclosing.getNameAsString())
          || call.getArguments().size() != enclosing.getParameters().size()
          || isWrappedForward(call);
    }

    /** The call forwards the method's work to the adaptee, bare or with its result reshaped. */
    static boolean forwards(MethodCallExpr call) {
      return isForwardingUse(call) || isWrappedForward(call);
    }

    void add(
        Model model,
        ClassInfo holder,
        Set<String> targets,
        ClassInfo context,
        Type type,
        List<MethodCallExpr> calls) {
      String project = model.adapteeType(context, type);
      String external = project == null ? model.externalType(context, type) : null;
      if (project == null && external == null) {
        return;
      }
      if (project != null) {
        ClassInfo typeInfo = model.classes.get(project);
        Set<String> related = new LinkedHashSet<>(model.transitiveSupertypes(project));
        related.add(project);
        if (project.equals(holder.fqn)
            || model.transitiveSupertypes(holder.fqn).contains(project)
            || related.stream().anyMatch(targets::contains)
            || typeInfo.isAbstractType() && concreteSubtypes(model, project) >= 2) {
          return;
        }
      }
      List<MethodCallExpr> reached = new ArrayList<>();
      Set<String> used = new LinkedHashSet<>();
      for (MethodCallExpr call : calls) {
        Optional<Set<String>> targetsOfCall =
            call.findAncestor(MethodDeclaration.class).map(reach::get);
        if (targetsOfCall.isEmpty() || targetsOfCall.get().isEmpty()) {
          continue;
        }
        reached.add(call);
        used.addAll(targetsOfCall.get());
      }
      if (used.isEmpty()
          || reached.stream().noneMatch(AdapterEvidence::translates)
          || reached.stream().noneMatch(AdapterEvidence::forwards)) {
        return;
      }
      this.targets.addAll(used);
      if (project != null) {
        adaptees.add(project);
      } else {
        externalAdaptees.add(external);
      }
    }
  }

  /** The calls on one captured variable or outer field, and the type that variable has. */
  private static final class Captured {
    final Object key;
    final Type type;
    final ClassInfo context;
    final List<MethodCallExpr> calls = new ArrayList<>();

    Captured(Object key, Type type, ClassInfo context) {
      this.key = key;
      this.type = type;
      this.context = context;
    }
  }

  /**
   * A nested, local or anonymous adapter's adaptee is a local, parameter or field of the code
   * around it: each bare name its Target methods call a method on is looked up outward from the
   * class body, at that use (names the class itself declares or inherits are its own fields).
   * Calls are grouped by the declaration they resolve to, not by name.
   */
  private static void capturedAdaptees(
      Model model, ClassInfo info, Set<String> targets, AdapterEvidence evidence) {
    Set<String> own = new LinkedHashSet<>();
    model.adapteeFields(info).forEach(f -> own.add(f.variable().getNameAsString()));
    List<Captured> groups = new ArrayList<>();
    for (MethodDeclaration m : info.methods) {
      if (m.getBody().isEmpty()) {
        continue;
      }
      for (MethodCallExpr call : m.getBody().get().findAll(MethodCallExpr.class)) {
        if (!(call.getScope().orElse(null) instanceof NameExpr use) || isObjectMethod(call)) {
          continue;
        }
        String name = use.getNameAsString();
        if (own.contains(name)) {
          continue;
        }
        Node declaration = declarationOf(use);
        Object key;
        Type type;
        ClassInfo context = info.owner;
        if (declaration != null) {
          if (isInside(declaration, info.node)) {
            continue; // declared inside the class itself
          }
          key = declaration;
          type =
              declaration instanceof Parameter p
                  ? p.getType()
                  : ((VariableDeclarator) declaration).getType();
          Type bound = methodTypeBound(declaration, type);
          if (bound != null) {
            type = bound;
          }
        } else {
          FieldRef field = model.fieldNamed(info.owner, name);
          if (field == null) {
            continue;
          }
          key = "field:" + field.declaring().fqn + "." + name;
          type = field.variable().getType();
          context = field.declaring();
        }
        Captured group = null;
        for (Captured g : groups) {
          if (g.key == key || key instanceof String && key.equals(g.key)) {
            group = g;
          }
        }
        if (group == null) {
          group = new Captured(key, type, context);
          groups.add(group);
        }
        group.calls.add(call);
      }
    }
    for (Captured g : groups) {
      evidence.add(model, info, targets, g.context, g.type, g.calls);
    }
  }

  /**
   * {@code type} names a type parameter of a method or constructor around {@code declaration}:
   * its first bound, else {@code null}.
   */
  private static Type methodTypeBound(Node declaration, Type type) {
    if (!type.isClassOrInterfaceType() || type.asClassOrInterfaceType().getScope().isPresent()) {
      return null;
    }
    String name = type.asClassOrInterfaceType().getNameAsString();
    for (Node n = declaration; n != null; n = n.getParentNode().orElse(null)) {
      if (n instanceof NodeWithTypeParameters<?> generic
          && (n instanceof MethodDeclaration || n instanceof ConstructorDeclaration)) {
        for (TypeParameter p : generic.getTypeParameters()) {
          if (p.getNameAsString().equals(name) && !p.getTypeBound().isEmpty()) {
            return p.getTypeBound().get(0);
          }
        }
      }
    }
    return null;
  }

  private static boolean isInside(Node node, Node ancestor) {
    for (Node n = node; n != null; n = n.getParentNode().orElse(null)) {
      if (n == ancestor) {
        return true;
      }
    }
    return false;
  }

  /**
   * The superclass is a skeletal base for the Target: some other subtype also implements one of
   * the holder's outside Targets. That is inheritance reuse, not an adaptee.
   */
  private static boolean skeletalFamily(
      Model model, ClassInfo holder, String superclass, Set<String> outside) {
    for (String sub : model.transitiveSubtypes(superclass)) {
      if (sub.equals(holder.fqn)) {
        continue;
      }
      Set<String> supers = model.transitiveSupertypes(sub);
      if (outside.stream().anyMatch(supers::contains)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Class adapter: {@code extends Adaptee implements Target}, a Target method calls Adaptee. The
   * Target must be unrelated to the Adaptee: neither in its hierarchy nor a subtype of a Target in
   * it (a shared marker interface without methods is allowed).
   */
  private static void classAdapters(
      Model model, ClassInfo info, Set<String> targets, AdapterEvidence evidence) {
    for (String superclass : info.supertypes) {
      ClassInfo adaptee = model.classes.get(superclass);
      if (adaptee == null || adaptee.isInterface) {
        continue;
      }
      Set<String> adapteeSide = new LinkedHashSet<>(model.transitiveSupertypes(superclass));
      adapteeSide.add(superclass);
      // A Target on the adaptee's side, or one sharing a Target with it (slf4j's
      // LocationAwareLogger extends Logger, which the superclass implements), is no outside
      // Target. A shared method-less marker interface does not make the two compatible.
      Set<String> outside = new LinkedHashSet<>(targets);
      outside.removeAll(adapteeSide);
      outside.removeIf(
          t ->
              model.transitiveSupertypes(t).stream()
                  .anyMatch(s -> adapteeSide.contains(s) && targets.contains(s)));
      if (outside.isEmpty() || skeletalFamily(model, info, superclass, outside)) {
        continue;
      }
      Set<String> inherited = new LinkedHashSet<>();
      for (String fqn : adapteeSide) {
        model.classes.get(fqn).methods.stream()
            .filter(m -> !m.isPrivate() && !m.isStatic())
            .forEach(m -> inherited.add(m.getNameAsString()));
      }
      Set<String> own = new LinkedHashSet<>();
      info.methods.forEach(m -> own.add(m.getNameAsString()));
      outside.forEach(t -> model.classes.get(t).methods.forEach(m -> own.add(m.getNameAsString())));
      Map<MethodDeclaration, Set<String>> reach = model.targetReach(info, outside);
      for (MethodDeclaration m : info.methods) {
        Set<String> reached = reach.get(m);
        if (reached == null || m.getBody().isEmpty()) {
          continue;
        }
        for (MethodCallExpr call : m.getBody().get().findAll(MethodCallExpr.class)) {
          if (call.getScope()
                  .map(sc -> sc instanceof ThisExpr || sc instanceof SuperExpr)
                  .orElse(true)
              && inherited.contains(call.getNameAsString())
              && !own.contains(call.getNameAsString())
              && AdapterEvidence.translates(call)
              && AdapterEvidence.forwards(call)
              && call.findAncestor(MethodDeclaration.class).filter(a -> a == m).isPresent()) {
            evidence.targets.addAll(reached);
            evidence.adaptees.add(superclass);
          }
        }
      }
    }
  }

  /**
   * Bridge per the Wikipedia Bridge_pattern page: an abstraction and its implementation
   * in <em>separate</em> class hierarchies, the abstraction implemented by delegating to an
   * Implementor object it is configured with at run time. Every condition below is required:
   *
   * <ul>
   *   <li>ABSTRACTION — a class (abstract or not) with ≥1 subclass, its REFINED_ABSTRACTIONs.
   *   <li>IMPLEMENTOR — the type of a non-static field of the ABSTRACTION: a project interface or
   *       abstract class whose hierarchy ({@code S} and its transitive subtypes) shares no type
   *       with the abstraction's (the class, its transitive supertypes and subtypes). That rules
   *       out {@code Handler → Handler}, {@code Node.parent} and an implementor implemented by a
   *       refined abstraction.
   *   <li>CONCRETE_IMPLEMENTOR — ≥2 transitive concrete subtypes of {@code S} (classes, enums,
   *       records, anonymous and local classes, never abstract classes or interfaces), plus
   *       lambdas and method references whose target type is {@code S} or a subtype (see
   *       {@link Model#lambdaTarget}), named {@code pkg.Owner$lambda$n}.
   *   <li>Run-time binding — some binding of the field (initializer or assignment in the
   *       abstraction or a subclass) is not a fixed {@code new X()}, lambda, method reference or
   *       {@code null}: a constructor or setter parameter, a factory call, another field.
   *   <li>Delegation — the abstraction or a subclass calls a method on the field ({@link
   *       #callsOnField} in strict mode: shadowing parameters and locals, and {@code
   *       java.lang.Object} methods, do not count; {@code super.f.m()} does).
   *   <li>Implementation, not a plug-in or a queried value — at least two methods of the
   *       abstraction or its subclasses forward to the field ({@link #isForwardingUse}: the call
   *       is the statement, or what the method returns), and those forwarding calls are at least
   *       half of the calls on the field. One hook ({@code logger.log}, {@code cumulator.cumulate}
   *       stored into a local) is Strategy. A field that is only read inside larger expressions
   *       ({@code JavaType}, config, annotation lookup) is not an implementor.
   * </ul>
   *
   * <p>The page's C# example (a concrete holder implementing an abstraction interface, with no
   * subclass) is <b>not</b> reported: it has no RefinedAbstraction, and the shape is any Strategy
   * Context that implements an interface. The page's Java example (one {@code Logger.log} hook) is
   * not reported either: that shape is the Strategy subset described above. A class may still be
   * reported as both STRATEGY and BRIDGE when the implementor actually carries several of the
   * abstraction's operations.
   */
  private void detectBridge(Model model, List<PatternInstance> out) {
    Map<String, Set<String>> lambdas = model.lambdaImplementors();
    for (ClassInfo info : model.named()) {
      if (info.isInterface) {
        continue;
      }
      Set<String> subclasses = model.transitiveSubtypes(info.fqn);
      Set<String> refined = new LinkedHashSet<>();
      for (String sub : subclasses) {
        if (!model.classes.get(sub).isInterface) {
          refined.add(sub);
        }
      }
      if (refined.isEmpty()) {
        continue;
      }
      Set<String> abstractionSide = new LinkedHashSet<>(subclasses);
      abstractionSide.add(info.fqn);
      abstractionSide.addAll(model.transitiveSupertypes(info.fqn));
      List<ClassInfo> invokers = new ArrayList<>();
      invokers.add(info);
      subclasses.forEach(sub -> invokers.add(model.classes.get(sub)));
      Set<String> reported = new LinkedHashSet<>();
      for (FieldDeclaration field : info.fields) {
        if (field.isStatic()) {
          continue;
        }
        for (VariableDeclarator var : field.getVariables()) {
          String type = model.resolve(info, var.getType());
          ClassInfo typeInfo = type == null ? null : model.classes.get(type);
          if (typeInfo == null || !typeInfo.isAbstractType() || reported.contains(type)) {
            continue;
          }
          Set<String> implementorSide = new LinkedHashSet<>(model.transitiveSubtypes(type));
          implementorSide.add(type);
          if (implementorSide.stream().anyMatch(abstractionSide::contains)) {
            continue;
          }
          Set<String> concrete = new LinkedHashSet<>();
          for (String t : implementorSide) {
            ClassInfo c = model.classes.get(t);
            if (!c.isAbstractType()) {
              concrete.add(t);
            }
            concrete.addAll(lambdas.getOrDefault(t, Set.of()));
          }
          String name = var.getNameAsString();
          if (concrete.size() < 2
              || !boundAtRunTime(model, info, var, invokers)
              || !delegatesAsImplementation(invokers, info, name)) {
            continue;
          }
          reported.add(type);
          Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
          roles.put(PatternRole.ABSTRACTION, Set.of(info.fqn));
          roles.put(PatternRole.REFINED_ABSTRACTION, refined);
          roles.put(PatternRole.IMPLEMENTOR, Set.of(type));
          roles.put(PatternRole.CONCRETE_IMPLEMENTOR, concrete);
          out.add(new PatternInstance(PatternType.BRIDGE, roles));
        }
      }
    }
  }

  /**
   * The field is the abstraction's implementation, not a single strategy hook and not a value
   * that methods only query. See {@code detectBridge}.
   */
  private static boolean delegatesAsImplementation(
      List<ClassInfo> invokers, ClassInfo holder, String field) {
    Set<MethodDeclaration> forwardingMethods = new LinkedHashSet<>();
    int forwarding = 0;
    int other = 0;
    for (ClassInfo invoker : invokers) {
      for (MethodCallExpr call : callsOnField(invoker, holder, field, true)) {
        if (isForwardingUse(call)) {
          forwarding++;
          call.findAncestor(MethodDeclaration.class).ifPresent(forwardingMethods::add);
        } else {
          other++;
        }
      }
    }
    return forwardingMethods.size() >= 2 && forwarding >= other;
  }

  /**
   * The call is the method's work handed to the receiver: it is the whole statement, or the value
   * the method returns. A call nested in a condition, an argument or an assignment is a query or
   * a partial step.
   */
  private static boolean isForwardingUse(MethodCallExpr call) {
    Node parent = call.getParentNode().orElse(null);
    while (parent instanceof EnclosedExpr || parent instanceof CastExpr) {
      parent = parent.getParentNode().orElse(null);
    }
    return parent instanceof ExpressionStmt || parent instanceof ReturnStmt;
  }

  /**
   * The call is an argument of another call (a reshaping step such as {@code
   * format(adaptee.get())}) and that outer call is itself the whole statement or the returned
   * value. A condition or an assignment still disqualifies it.
   */
  private static boolean isWrappedForward(MethodCallExpr call) {
    Node child = call;
    boolean wrapped = false;
    Node parent = child.getParentNode().orElse(null);
    while (parent != null) {
      if (parent instanceof EnclosedExpr || parent instanceof CastExpr) {
        // transparent
      } else if (parent instanceof MethodCallExpr outer && outer.getArguments().contains(child)) {
        wrapped = true;
      } else {
        break;
      }
      child = parent;
      parent = child.getParentNode().orElse(null);
    }
    return wrapped && (parent instanceof ExpressionStmt || parent instanceof ReturnStmt);
  }

  /**
   * Some binding of {@code field} — its initializer, or a {@code f = e} / {@code this.f = e} /
   * {@code super.f = e} in a constructor, method or instance initializer of {@code invokers}
   * where {@code f} is not shadowed — is chosen at run time: anything but {@code new X(..)}, a
   * lambda, a method reference, {@code null} or a static constant ({@code Impl.NOOP}). No binding
   * at all (field injection, Lombok) is no evidence of one.
   */
  private static boolean boundAtRunTime(
      Model model, ClassInfo holder, VariableDeclarator field, List<ClassInfo> invokers) {
    String name = field.getNameAsString();
    List<Expression> values = new ArrayList<>();
    List<ClassInfo> scopes = new ArrayList<>();
    field
        .getInitializer()
        .ifPresent(
            v -> {
              values.add(v);
              scopes.add(holder);
            });
    for (ClassInfo invoker : invokers) {
      List<Node> callables = new ArrayList<>(invoker.methods);
      callables.addAll(invoker.constructors);
      invoker.initializers.stream().filter(i -> !i.isStatic()).forEach(callables::add);
      for (Node callable : callables) {
        for (AssignExpr assign : callable.findAll(AssignExpr.class)) {
          if (assign.getOperator() == AssignExpr.Operator.ASSIGN
              && isFieldRef(assign.getTarget(), name, true)) {
            values.add(assign.getValue());
            scopes.add(invoker);
          }
        }
      }
    }
    for (int i = 0; i < values.size(); i++) {
      if (!isFixedBinding(model, scopes.get(i), unwrap(values.get(i)))) {
        return true;
      }
    }
    return false;
  }

  private static boolean isFixedBinding(Model model, ClassInfo context, Expression value) {
    return value instanceof ObjectCreationExpr
        || value instanceof LambdaExpr
        || value instanceof MethodReferenceExpr
        || value instanceof NullLiteralExpr
        || value instanceof FieldAccessExpr fa
            && fa.getScope() instanceof NameExpr type
            && model.resolveName(context, type.getNameAsString(), null) != null;
  }

  private static Expression unwrap(Expression e) {
    while (e instanceof EnclosedExpr || e instanceof CastExpr) {
      e = e instanceof EnclosedExpr enclosed ? enclosed.getInner() : ((CastExpr) e).getExpression();
    }
    return e;
  }

  /**
   * Flyweight: a class with a {@code Map}-typed field used
   * as a shared-instance cache &mdash; evidenced by a {@code computeIfAbsent} call on it, or a
   * {@code containsKey}+{@code put} pair in the same method body (the classic "check then
   * create" flyweight-factory idiom). It is the highest false-positive-risk
   * detector of the four: structurally, a flyweight factory and any memoising cache look the
   * same. The value type must resolve to a project class, which screens out caches of JDK types
   * like {@code Map<String, String>}.
   */
  private void detectFlyweight(Model model, List<PatternInstance> out) {
    for (ClassInfo info : model.named()) {
      for (FieldDeclaration field : info.fields) {
        for (VariableDeclarator var : field.getVariables()) {
          Type type = var.getType();
          if (!type.isClassOrInterfaceType()) {
            continue;
          }
          ClassOrInterfaceType coit = type.asClassOrInterfaceType();
          if (!model.isJdkType(info, null, coit, MAP_TYPES)) {
            continue;
          }
          var typeArgs = coit.getTypeArguments();
          if (typeArgs.isEmpty() || typeArgs.get().size() < 2) {
            continue;
          }
          if (!usesFieldAsFlyweightCache(info, var.getNameAsString())) {
            continue;
          }
          String valueFqn = model.resolve(info, typeArgs.get().get(1));
          if (valueFqn == null) {
            continue;
          }
          Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
          roles.put(PatternRole.FLYWEIGHT_FACTORY, Set.of(info.fqn));
          roles.put(PatternRole.CONCRETE_FLYWEIGHT, Set.of(valueFqn));
          out.add(new PatternInstance(PatternType.FLYWEIGHT, roles));
        }
      }
    }
  }

  /**
   * True if some method body either calls {@code computeIfAbsent} on the named field, or calls
   * both a {@code containsKey}-named and a {@code put}-named method on it.
   */
  private static boolean usesFieldAsFlyweightCache(ClassInfo info, String fieldName) {
    for (MethodDeclaration m : info.methods) {
      if (m.getBody().isEmpty()) {
        continue;
      }
      List<MethodCallExpr> onField =
          m.getBody().get().findAll(MethodCallExpr.class).stream()
              .filter(c -> c.getScope().filter(s -> isFieldRef(s, fieldName)).isPresent())
              .toList();
      if (onField.stream().anyMatch(c -> c.getNameAsString().equals("computeIfAbsent"))) {
        return true;
      }
      boolean hasContainsKey =
          onField.stream().anyMatch(c -> c.getNameAsString().equals("containsKey"));
      boolean hasPut = onField.stream().anyMatch(c -> c.getNameAsString().equals("put"));
      if (hasContainsKey && hasPut) {
        return true;
      }
    }
    return false;
  }

  /**
   * Calls in {@code invoker}'s methods whose receiver is {@code holder}'s field {@code field}:
   * {@code f.m()}, {@code this.f.m()}, through an accessor ({@code a().m()}, where {@code holder}
   * declares a parameterless method whose whole body is {@code return f;} — identified by that
   * body, not its name), or through a local initialised from either ({@code X x = a(); x.m()}).
   * {@code invoker} is {@code holder} or, for BRIDGE, one of its subclasses.
   */
  private static List<MethodCallExpr> callsOnField(
      ClassInfo invoker, ClassInfo holder, String field) {
    return callsOnField(invoker, holder, field, false);
  }

  /**
   * {@code strict} (BRIDGE and ADAPTER; the others keep their earlier behaviour): in a method
   * that declares a parameter, local or lambda parameter named {@code field}, a bare name is that
   * variable, not the field (only {@code this.f} counts there); {@code super.f} counts; calls of
   * {@code java.lang.Object} methods ({@code toString()}, {@code hashCode()}, ...) do not. A
   * local assigned anywhere in the method ({@code local = other;}) is no alias, and inside an
   * anonymous or local class only a captured bare name counts ({@link #capturedFromOutside}).
   */
  private static List<MethodCallExpr> callsOnField(
      ClassInfo invoker, ClassInfo holder, String field, boolean strict) {
    Set<String> accessors = new LinkedHashSet<>();
    for (MethodDeclaration m : holder.methods) {
      if (m.getParameters().isEmpty()
          && !m.isStatic()
          && m.getBody().map(BlockStmt::getStatements).filter(s -> s.size() == 1).isPresent()
          && m.getBody().get().getStatement(0) instanceof ReturnStmt r
          && r.getExpression().filter(e -> isFieldRef(e, field, strict)).isPresent()) {
        accessors.add(m.getNameAsString());
      }
    }
    List<MethodCallExpr> calls = new ArrayList<>();
    for (MethodDeclaration m : invoker.methods) {
      if (m.getBody().isEmpty()) {
        continue;
      }
      // A local is an alias only if its name is declared once in the method: names are matched
      // textually, so a second declaration in a sibling block could be a different variable.
      Map<String, Integer> declarations = declaredNames(m);
      Set<String> aliases = new LinkedHashSet<>();
      Set<String> reassigned = new LinkedHashSet<>();
      if (strict) {
        for (AssignExpr assign : m.getBody().get().findAll(AssignExpr.class)) {
          if (assign.getTarget() instanceof NameExpr n) {
            reassigned.add(n.getNameAsString());
          }
        }
      }
      for (VariableDeclarator local : m.getBody().get().findAll(VariableDeclarator.class)) {
        if (declarations.get(local.getNameAsString()) == 1
            && !reassigned.contains(local.getNameAsString())
            && local
                .getInitializer()
                .filter(i -> readsOuterField(i, field, accessors, strict, m))
                .isPresent()) {
          aliases.add(local.getNameAsString());
        }
      }
      m.getBody().get().findAll(MethodCallExpr.class).stream()
          .filter(c -> !strict || !isObjectMethod(c))
          .filter(
              c ->
                  c.getScope()
                      .filter(
                          s ->
                              readsOuterField(s, field, accessors, strict, m)
                                  || s instanceof NameExpr n
                                      && aliases.contains(n.getNameAsString()))
                      .isPresent())
          .forEach(calls::add);
    }
    return calls;
  }

  /** Parameter, local and lambda-parameter names declared in {@code m}, with counts. */
  private static Map<String, Integer> declaredNames(MethodDeclaration m) {
    Map<String, Integer> declarations = new LinkedHashMap<>();
    m.getParameters().forEach(p -> declarations.merge(p.getNameAsString(), 1, Integer::sum));
    m.getBody()
        .get()
        .findAll(VariableDeclarator.class)
        .forEach(v -> declarations.merge(v.getNameAsString(), 1, Integer::sum));
    for (LambdaExpr lambda : m.getBody().get().findAll(LambdaExpr.class)) {
      lambda.getParameters().forEach(p -> declarations.merge(p.getNameAsString(), 1, Integer::sum));
    }
    return declarations;
  }

  /** A call of a {@code java.lang.Object} method, by name and arity. */
  private static boolean isObjectMethod(MethodCallExpr call) {
    int n = call.getArguments().size();
    return switch (call.getNameAsString()) {
      case "toString", "hashCode", "getClass", "notify", "notifyAll", "clone", "finalize" -> n == 0;
      case "equals" -> n == 1;
      case "wait" -> n <= 2;
      default -> false;
    };
  }

  /**
   * {@link #readsField}, and with {@code strict} the field is the one of {@code m}'s class, not
   * of an anonymous or local class around {@code e} ({@link #capturedFromOutside}).
   */
  private static boolean readsOuterField(
      Expression e, String field, Set<String> accessors, boolean strict, MethodDeclaration m) {
    return readsField(e, field, accessors, strict)
        && (!strict || capturedFromOutside(e, field, innerClasses(e, m)));
  }

  /**
   * Inside the anonymous or local classes {@code inner}, {@code this.f}, {@code super.f} and
   * {@code this.a()} name the inner class's members; a bare {@code f} or {@code a()} is captured
   * from outside unless one of them declares a field {@code f} (or a parameterless method {@code
   * a}), and a qualified {@code Outer.this.f} / {@code Outer.this.a()} is captured unless {@code
   * Outer} names one of the local classes. Members an inner class inherits are not seen.
   */
  private static boolean capturedFromOutside(Expression e, String field, List<Node> inner) {
    if (inner.isEmpty()) {
      return true;
    }
    Expression scope =
        e instanceof FieldAccessExpr fa
            ? fa.getScope()
            : e instanceof MethodCallExpr call ? call.getScope().orElse(null) : null;
    if (scope instanceof ThisExpr qualified && qualified.getTypeName().isPresent()) {
      String outer = qualified.getTypeName().get().getIdentifier();
      return inner.stream()
          .noneMatch(c -> c instanceof TypeDeclaration<?> t && t.getNameAsString().equals(outer));
    }
    if (e instanceof NameExpr) {
      return inner.stream().noneMatch(c -> declaresField(c, field));
    }
    if (e instanceof MethodCallExpr call && call.getScope().isEmpty()) {
      return inner.stream()
          .noneMatch(
              c ->
                  members(c).stream()
                      .anyMatch(
                          b ->
                              b instanceof MethodDeclaration md
                                  && md.getParameters().isEmpty()
                                  && md.getNameAsString().equals(call.getNameAsString())));
    }
    return false;
  }

  private static boolean declaresField(Node inner, String field) {
    return members(inner).stream()
            .anyMatch(
                b ->
                    b instanceof FieldDeclaration f
                        && f.getVariables().stream()
                            .anyMatch(v -> v.getNameAsString().equals(field)))
        || inner instanceof RecordDeclaration r
            && r.getParameters().stream().anyMatch(p -> p.getNameAsString().equals(field));
  }

  private static List<BodyDeclaration<?>> members(Node inner) {
    return inner instanceof ObjectCreationExpr creation
        ? creation.getAnonymousClassBody().orElseGet(NodeList::new)
        : ((TypeDeclaration<?>) inner).getMembers();
  }

  /**
   * The anonymous class bodies ({@link ObjectCreationExpr}) and local classes whose body holds
   * {@code node}, between it and {@code stop}, innermost first. A {@code new X(arg) {..}}
   * argument is outside the anonymous class.
   */
  private static List<Node> innerClasses(Node node, Node stop) {
    List<Node> inner = new ArrayList<>();
    Node child = node;
    for (Node n = node.getParentNode().orElse(null);
        n != null && n != stop;
        child = n, n = n.getParentNode().orElse(null)) {
      if (n instanceof ObjectCreationExpr creation
              && creation.getAnonymousClassBody().isPresent()
              && child instanceof BodyDeclaration<?>
          || n instanceof TypeDeclaration<?> t && isLocalType(t)) {
        inner.add(n);
      }
    }
    return inner;
  }

  /** {@code e} reads the field directly or through one of its parameterless accessors. */
  private static boolean readsField(
      Expression e, String field, Set<String> accessors, boolean strict) {
    return isFieldRef(e, field, strict)
        || e instanceof MethodCallExpr call
            && call.getArguments().isEmpty()
            && accessors.contains(call.getNameAsString())
            && call.getScope().map(s -> s instanceof ThisExpr).orElse(true);
  }

  private static boolean isFieldRef(Expression e, String field) {
    return isFieldRef(e, field, false);
  }

  /**
   * {@code f} or {@code this.f}; with {@code strict}, {@code f} must not be shadowed at that
   * point ({@link #shadowedAt}) and {@code super.f} counts too.
   */
  private static boolean isFieldRef(Expression e, String field, boolean strict) {
    return e instanceof NameExpr n
            && n.getNameAsString().equals(field)
            && !(strict && shadowedAt(n))
        || e instanceof FieldAccessExpr fa
            && (fa.getScope() instanceof ThisExpr || strict && fa.getScope() instanceof SuperExpr)
            && fa.getNameAsString().equals(field);
  }

  private static boolean shadowedAt(NameExpr use) {
    return declarationOf(use) != null;
  }

  /**
   * The declaration of the variable {@code use} names, if one is in scope at {@code use}: a
   * parameter (method, constructor, lambda, catch), a local declared earlier in an enclosing
   * block, a {@code for}/for-each variable or a try resource. A {@link Parameter} or a {@link
   * VariableDeclarator}; {@code null} when the name is not a local (then it is a field). Stops at
   * the enclosing type declaration.
   */
  private static Node declarationOf(NameExpr use) {
    String name = use.getNameAsString();
    Node child = use;
    for (Node n = use.getParentNode().orElse(null);
        n != null && !(n instanceof TypeDeclaration<?> t && !isLocalType(t));
        child = n, n = n.getParentNode().orElse(null)) {
      if (n instanceof NodeWithParameters<?> p) {
        for (Parameter x : p.getParameters()) {
          if (x.getNameAsString().equals(name)) {
            return x;
          }
        }
      }
      if (n instanceof CatchClause c && c.getParameter().getNameAsString().equals(name)) {
        return c.getParameter();
      }
      if (n instanceof ForEachStmt f && child == f.getBody()) {
        VariableDeclarator d = declaration(f.getVariable(), name);
        if (d != null) {
          return d;
        }
      }
      if (n instanceof ForStmt f) {
        for (Expression init : f.getInitialization()) {
          VariableDeclarator d = declaration(init, name);
          if (d != null && !isInside(use, d)) {
            return d;
          }
        }
      }
      if (n instanceof TryStmt t && child == t.getTryBlock()) {
        for (Expression resource : t.getResources()) {
          VariableDeclarator d = declaration(resource, name);
          if (d != null) {
            return d;
          }
        }
      }
      if (n instanceof BlockStmt b) {
        for (Statement st : b.getStatements()) {
          if (st == child) {
            break;
          }
          if (st instanceof ExpressionStmt es) {
            VariableDeclarator d = declaration(es.getExpression(), name);
            if (d != null) {
              return d;
            }
          }
        }
      }
    }
    return null;
  }

  private static boolean isLocalType(TypeDeclaration<?> type) {
    return type.getParentNode()
        .filter(
            p -> p instanceof LocalClassDeclarationStmt || p instanceof LocalRecordDeclarationStmt)
        .isPresent();
  }

  private static VariableDeclarator declaration(Expression e, String name) {
    if (e instanceof VariableDeclarationExpr v) {
      for (VariableDeclarator d : v.getVariables()) {
        if (d.getNameAsString().equals(name)) {
          return d;
        }
      }
    }
    return null;
  }

  /**
   * Every {@code .java} file under {@code root} outside {@code .git} and outside any
   * non-production source set, in sorted order so the run is reproducible across file systems.
   */
  private List<Path> javaFilesUnder(Path root) throws IOException {
    try (Stream<Path> walk = Files.walk(root)) {
      return walk.filter(p -> !p.toString().contains(GIT_DIR_SEGMENT))
          .filter(p -> !isNonProductionSource(root.relativize(p)))
          .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .filter(p -> p.toString().endsWith(".java"))
          .sorted()
          .toList();
    }
  }

  /**
   * The path is in a non-production source set ({@code src/test}, {@code src/jmh}, Gradle's
   * {@code src/fooTest}) or under a non-production module: a directory above the first {@code
   * src} whose {@code -}-separated name has a token in {@link #NON_PRODUCTION_DIR_TOKENS}
   * ({@code guava-tests}, {@code javaparser-symbol-solver-testing}, Netty's {@code
   * testsuite-http2}, {@code example}, {@code microbench}). Without a {@code src} directory
   * (Guava's {@code guava-tests/test/com/...}) every directory is checked. These are
   * build-layout names, not project identifiers.
   */
  public static boolean isNonProductionSource(Path relative) {
    for (int i = 0; i + 1 < relative.getNameCount(); i++) {
      String dir = relative.getName(i).toString();
      if (dir.equals("src")) {
        // Below src/ only the source-set name counts; deeper directories are Java packages
        // (jsoup ships org.jsoup.examples in its main jar).
        String set = i + 2 < relative.getNameCount() ? relative.getName(i + 1).toString() : "";
        return NON_PRODUCTION_SOURCE_SETS.contains(set) || set.endsWith("Test");
      }
      for (String token : dir.toLowerCase(Locale.ROOT).split("-")) {
        if (NON_PRODUCTION_DIR_TOKENS.contains(token)) {
          return true;
        }
      }
    }
    return false;
  }

  /** Java 21, as every other parser in CHC; the library default is below Java 14. */
  private static JavaParser newParser() {
    ParserConfiguration configuration = new ParserConfiguration();
    configuration.setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
    return new JavaParser(configuration);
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

  /** One compilation unit's package and non-static imports ({@code .*} kept for on-demand). */
  private record FileScope(String packageName, List<String> imports) {

    static FileScope of(CompilationUnit cu) {
      List<String> imports = new ArrayList<>();
      for (ImportDeclaration imp : cu.getImports()) {
        if (!imp.isStatic()) {
          imports.add(imp.getNameAsString() + (imp.isAsterisk() ? ".*" : ""));
        }
      }
      return new FileScope(
          cu.getPackageDeclaration().map(pd -> pd.getNameAsString()).orElse(""), imports);
    }
  }

  /**
   * A class, interface, enum or record ({@code synthetic == false}), or an anonymous or local
   * class ({@code synthetic == true}, named under its {@link #owner}). Only named types hold
   * roles; synthetic ones only count as subtypes.
   */
  private static final class ClassInfo {
    final String fqn;
    final Node node;
    final FileScope scope;
    final ClassInfo owner;
    final boolean synthetic;
    boolean isInterface;
    boolean isAbstract;
    boolean isEnum;
    int enumConstants;
    final Set<String> typeParameters = new LinkedHashSet<>();
    final List<ClassOrInterfaceType> declaredSupertypes = new ArrayList<>();
    final List<FieldDeclaration> fields = new ArrayList<>();
    final List<ConstructorDeclaration> constructors = new ArrayList<>();
    final List<MethodDeclaration> methods = new ArrayList<>();
    final List<InitializerDeclaration> initializers = new ArrayList<>();
    /** Record components, as field-like declarations (ADAPTER only; other detectors skip them). */
    final List<VariableDeclarator> components = new ArrayList<>();
    /** First bound of each class type parameter that has a bound. */
    final Map<String, ClassOrInterfaceType> typeParameterBounds = new LinkedHashMap<>();
    /** {@link #declaredSupertypes} that resolve to project types, filled by {@link Model#link}. */
    final Set<String> supertypes = new LinkedHashSet<>();

    ClassInfo(String fqn, Node node, FileScope scope, ClassInfo owner, boolean synthetic) {
      this.fqn = fqn;
      this.node = node;
      this.scope = scope;
      this.owner = owner;
      this.synthetic = synthetic;
    }

    boolean isAbstractType() {
      return isInterface || isAbstract;
    }

    void addMembers(NodeList<BodyDeclaration<?>> members) {
      for (BodyDeclaration<?> member : members) {
        if (member instanceof FieldDeclaration f) {
          fields.add(f);
        } else if (member instanceof MethodDeclaration m) {
          methods.add(m);
        } else if (member instanceof ConstructorDeclaration c) {
          constructors.add(c);
        } else if (member instanceof InitializerDeclaration i) {
          initializers.add(i);
        }
      }
    }
  }

  /** Every parsed type, plus the resolved supertype graph over them. */
  private static final class Model {
    final Map<String, ClassInfo> classes = new LinkedHashMap<>();
    final Map<Node, ClassInfo> byNode = new IdentityHashMap<>();
    final Map<ObjectCreationExpr, String> anonymousFqn = new IdentityHashMap<>();
    final Map<String, Set<String>> subtypes = new LinkedHashMap<>();
    /** Memoised {@link #transitiveSupertypes}; cleared whenever {@link #link} changes an edge. */
    private final Map<String, Set<String>> supertypeClosures = new java.util.HashMap<>();
    private List<ClassInfo> named = List.of();
    /** Lambdas and method references in source order, named {@code Owner$lambda$n} per owner. */
    private final List<FunctionalImpl> functions = new ArrayList<>();
    private Map<String, Set<String>> lambdaImplementors;

    void collect(CompilationUnit cu) {
      FileScope scope = FileScope.of(cu);
      String prefix = scope.packageName().isEmpty() ? "" : scope.packageName() + ".";
      for (TypeDeclaration<?> type : cu.getTypes()) {
        visit(type, prefix + type.getNameAsString(), scope, null);
      }
      // Anonymous and local classes, numbered per owning named type in source order.
      Map<ClassInfo, Integer> counters = new IdentityHashMap<>();
      Map<String, Integer> localCounters = new LinkedHashMap<>();
      for (Node node : cu.findAll(Node.class, n -> isAnonymous(n) || isLocal(n))) {
        ClassInfo owner = owner(node);
        if (owner == null) {
          continue;
        }
        if (node instanceof ObjectCreationExpr creation) {
          String fqn = owner.fqn + "$" + counters.merge(owner, 1, Integer::sum);
          ClassInfo info = new ClassInfo(fqn, creation, scope, owner, true);
          info.declaredSupertypes.add(creation.getType());
          info.addMembers(creation.getAnonymousClassBody().get());
          if (register(info)) {
            anonymousFqn.put(creation, fqn);
          }
        } else {
          // Numbered per owner and name, as javac does: Outer$1Local, Outer$2Local.
          TypeDeclaration<?> local = (TypeDeclaration<?>) node;
          String name = local.getNameAsString();
          int n = localCounters.merge(owner.fqn + "$" + name, 1, Integer::sum);
          ClassInfo info = describe(local, owner.fqn + "$" + n + name, scope, owner, true);
          if (info != null) {
            register(info);
          }
        }
      }
      Map<ClassInfo, Integer> lambdaCounters = new IdentityHashMap<>();
      for (Expression fn :
          cu.findAll(
              Expression.class, e -> e instanceof LambdaExpr || e instanceof MethodReferenceExpr)) {
        ClassInfo owner = owner(fn);
        if (owner != null) {
          String name = owner.fqn + "$lambda$" + lambdaCounters.merge(owner, 1, Integer::sum);
          functions.add(new FunctionalImpl(name, fn, owner));
        }
      }
    }

    /** A lambda or method reference, the named type it occurs in, and its synthetic name. */
    private record FunctionalImpl(String name, Expression expr, ClassInfo owner) {}

    private static boolean isAnonymous(Node n) {
      return n instanceof ObjectCreationExpr e && e.getAnonymousClassBody().isPresent();
    }

    private static boolean isLocal(Node n) {
      return n instanceof TypeDeclaration<?> t
          && t.getParentNode()
              .filter(
                  p ->
                      p instanceof LocalClassDeclarationStmt
                          || p instanceof LocalRecordDeclarationStmt)
              .isPresent();
    }

    private void visit(TypeDeclaration<?> type, String fqn, FileScope scope, ClassInfo owner) {
      ClassInfo info = describe(type, fqn, scope, owner, false);
      if (info == null || !register(info)) {
        return;
      }
      for (BodyDeclaration<?> member : type.getMembers()) {
        if (member instanceof TypeDeclaration<?> nested) {
          visit(nested, fqn + "." + nested.getNameAsString(), scope, info);
        }
      }
    }

    private static ClassInfo describe(
        TypeDeclaration<?> type, String fqn, FileScope scope, ClassInfo owner, boolean synthetic) {
      ClassInfo info = new ClassInfo(fqn, type, scope, owner, synthetic);
      if (type instanceof ClassOrInterfaceDeclaration c) {
        info.isInterface = c.isInterface();
        info.isAbstract = c.isAbstract();
        info.declaredSupertypes.addAll(c.getExtendedTypes());
        info.declaredSupertypes.addAll(c.getImplementedTypes());
      } else if (type instanceof EnumDeclaration e) {
        info.isEnum = true;
        info.enumConstants = e.getEntries().size();
        info.declaredSupertypes.addAll(e.getImplementedTypes());
      } else if (type instanceof RecordDeclaration r) {
        info.declaredSupertypes.addAll(r.getImplementedTypes());
        for (Parameter component : r.getParameters()) {
          info.components.add(
              new VariableDeclarator(component.getType().clone(), component.getNameAsString()));
        }
      } else {
        return null; // annotation types play no role
      }
      if (type instanceof NodeWithTypeParameters<?> generic) {
        for (TypeParameter p : generic.getTypeParameters()) {
          info.typeParameters.add(p.getNameAsString());
          if (!p.getTypeBound().isEmpty()) {
            info.typeParameterBounds.put(p.getNameAsString(), p.getTypeBound().get(0));
          }
        }
      }
      info.addMembers(type.getMembers());
      return info;
    }

    /** First FQN wins (files are walked in sorted order); false if it was already taken. */
    private boolean register(ClassInfo info) {
      if (classes.putIfAbsent(info.fqn, info) != null) {
        return false;
      }
      byNode.put(info.node, info);
      return true;
    }

    /**
     * Resolves every supertype edge, once all files are collected. Member types inherited from
     * supertypes are in scope (JLS §8.5), so resolving one edge can depend on another: edges are
     * re-resolved until nothing changes ({@code class NioByteUnsafe extends AbstractNioUnsafe}
     * needs its enclosing class's superclass edge first).
     */
    void link() {
      for (int pass = 0; pass < MAX_LINK_PASSES; pass++) {
        Map<ClassInfo, Set<String>> next = new IdentityHashMap<>();
        for (ClassInfo info : classes.values()) {
          ClassInfo context = info.synthetic ? info.owner : info;
          Set<String> resolved = new LinkedHashSet<>();
          for (ClassOrInterfaceType sup : info.declaredSupertypes) {
            String fqn = resolveName(context, sup.getNameWithScope(), info);
            if (fqn != null && !fqn.equals(info.fqn)) {
              resolved.add(fqn);
            }
          }
          next.put(info, resolved);
        }
        boolean changed = false;
        for (var entry : next.entrySet()) {
          if (!entry.getKey().supertypes.equals(entry.getValue())) {
            entry.getKey().supertypes.clear();
            entry.getKey().supertypes.addAll(entry.getValue());
            changed = true;
          }
        }
        supertypeClosures.clear();
        if (!changed) {
          break;
        }
      }
      for (ClassInfo info : classes.values()) {
        for (String sup : info.supertypes) {
          subtypes.computeIfAbsent(sup, k -> new LinkedHashSet<>()).add(info.fqn);
        }
      }
      named = classes.values().stream().filter(c -> !c.synthetic).toList();
    }

    List<ClassInfo> named() {
      return named;
    }

    /** The innermost named type whose body contains {@code node} (synthetic types → owner). */
    ClassInfo owner(Node node) {
      Optional<Node> parent = node.getParentNode();
      while (parent.isPresent()) {
        ClassInfo info = byNode.get(parent.get());
        if (info != null) {
          return info.synthetic ? info.owner : info;
        }
        parent = parent.get().getParentNode();
      }
      return null;
    }

    /** Some class in {@code info}'s hierarchy extends a JDK exception class. */
    boolean isThrowable(ClassInfo info) {
      List<String> hierarchy = new ArrayList<>(List.of(info.fqn));
      hierarchy.addAll(transitiveSupertypes(info.fqn));
      for (String fqn : hierarchy) {
        ClassInfo declarer = classes.get(fqn);
        ClassInfo context = declarer.synthetic ? declarer.owner : declarer;
        for (ClassOrInterfaceType sup : declarer.declaredSupertypes) {
          if (isJdkType(context, declarer, sup, THROWABLE_TYPES)) {
            return true;
          }
        }
      }
      return false;
    }

    /** The project interfaces and abstract classes above {@code info} that declare a method. */
    Set<String> targets(ClassInfo info) {
      Set<String> targets = new LinkedHashSet<>();
      for (String fqn : transitiveSupertypes(info.fqn)) {
        ClassInfo c = classes.get(fqn);
        if (c.isAbstractType()
            && c.methods.stream().anyMatch(m -> !m.isStatic() && !m.isPrivate())) {
          targets.add(fqn);
        }
      }
      return targets;
    }

    /**
     * The Target declaring {@code method} of {@code holder} (same name and arity, non-static,
     * non-private, and parameter types that do not differ where both resolve, see {@link
     * #sameParameterTypes}), for every such Target that is not a supertype of another one found:
     * a method may implement several unrelated Targets that each declare it, and an interface
     * its abstract superclass already implements is not a second Target. Empty if the method
     * implements no Target method.
     */
    Set<String> targetOf(ClassInfo holder, Set<String> targets, MethodDeclaration method) {
      Set<String> matching = new LinkedHashSet<>();
      if (method.isStatic() || method.isPrivate()) {
        return matching;
      }
      for (String fqn : targets) {
        ClassInfo target = classes.get(fqn);
        for (MethodDeclaration m : target.methods) {
          if (!m.isStatic()
              && !m.isPrivate()
              && m.getNameAsString().equals(method.getNameAsString())
              && m.getParameters().size() == method.getParameters().size()
              && sameParameterTypes(holder, method, target, m)) {
            matching.add(fqn);
            break;
          }
        }
      }
      Set<String> found = new LinkedHashSet<>();
      for (String fqn : matching) {
        if (matching.stream()
            .noneMatch(other -> !other.equals(fqn) && transitiveSupertypes(other).contains(fqn))) {
          found.add(fqn);
        }
      }
      return found;
    }

    /**
     * No parameter of {@code impl} (in {@code holder}) and {@code decl} (in {@code target}) is
     * known to differ: the simple names differ ({@code int} / {@code long}, {@code String} /
     * {@code Object}, {@code X[]} / {@code X}; varargs are arrays), or both resolve to different
     * project types. A type parameter of either method or class, or a type that is neither
     * primitive nor a class type, matches anything ({@code Sink<T>.put(T)} / {@code put(String)}).
     */
    private boolean sameParameterTypes(
        ClassInfo holder, MethodDeclaration impl, ClassInfo target, MethodDeclaration decl) {
      for (int i = 0; i < impl.getParameters().size(); i++) {
        String[] a = parameterKey(holder, impl, impl.getParameter(i));
        String[] b = parameterKey(target, decl, decl.getParameter(i));
        if (a != null
            && b != null
            && (!a[0].equals(b[0]) || a[1] != null && b[1] != null && !a[1].equals(b[1]))) {
          return false;
        }
      }
      return true;
    }

    /** {simple name with [] per dimension, project FQN with dims or null}, or null if unknown. */
    private String[] parameterKey(ClassInfo context, MethodDeclaration method, Parameter p) {
      Type type = p.getType();
      String dims = p.isVarArgs() ? "[]" : "";
      while (type.isArrayType()) {
        dims += "[]";
        type = type.asArrayType().getComponentType();
      }
      if (type.isPrimitiveType()) {
        return new String[] {type.asString() + dims, null};
      }
      if (!type.isClassOrInterfaceType()) {
        return null;
      }
      ClassOrInterfaceType written = type.asClassOrInterfaceType();
      String name = written.getNameAsString();
      if (written.getScope().isEmpty()) {
        if (method.getTypeParameters().stream().anyMatch(t -> t.getNameAsString().equals(name))) {
          return null;
        }
        for (ClassInfo c = context; c != null; c = c.owner) {
          if (c.typeParameters.contains(name)) {
            return null;
          }
        }
      }
      String fqn = resolve(context, written);
      return new String[] {name + dims, fqn == null ? null : fqn + dims};
    }

    /**
     * {@code holder}'s methods that implement a Target in {@code targets} ({@link #targetOf}),
     * each with its Targets, plus the same-class helpers they reach in up to {@link
     * #HELPER_DEPTH} calls ({@code read → lockedRead → implRead → readBytes} in the JDK's
     * {@code StreamDecoder}). A helper call is a bare or {@code this.} call, outside any inner
     * class, of a method {@code holder} declares with that name and arity (varargs included)
     * that a subclass cannot replace from outside the package: private, static, final,
     * package-private, or of a final class, a record, an anonymous class or an enum without
     * constant bodies. Not followed: a name with an overridable or Target-implementing candidate
     * among its overloads. A helper gets the Targets of every method reaching it.
     */
    Map<MethodDeclaration, Set<String>> targetReach(ClassInfo holder, Set<String> targets) {
      Map<MethodDeclaration, Set<String>> reach = new IdentityHashMap<>();
      List<MethodDeclaration> frontier = new ArrayList<>();
      for (MethodDeclaration m : holder.methods) {
        Set<String> found = targetOf(holder, targets, m);
        if (!found.isEmpty()) {
          reach.computeIfAbsent(m, k -> new LinkedHashSet<>()).addAll(found);
          frontier.add(m);
        }
      }
      boolean sealedClass =
          holder.node instanceof ObjectCreationExpr
              || holder.node instanceof EnumDeclaration e
                  && e.getEntries().stream().allMatch(c -> c.getClassBody().isEmpty())
              || holder.node instanceof RecordDeclaration
              || holder.node instanceof ClassOrInterfaceDeclaration c && c.isFinal();
      for (int depth = 0; depth < HELPER_DEPTH && !frontier.isEmpty(); depth++) {
        List<MethodDeclaration> next = new ArrayList<>();
        for (MethodDeclaration caller : frontier) {
          if (caller.getBody().isEmpty()) {
            continue;
          }
          for (MethodCallExpr call : caller.getBody().get().findAll(MethodCallExpr.class)) {
            if (!call.getScope().map(sc -> sc instanceof ThisExpr).orElse(true)
                || !innerClasses(call, caller).isEmpty()) {
              continue;
            }
            // Overloads are matched by name and arity only, so a name is followed only when
            // every candidate is a helper: one overridable or Target candidate may be the callee.
            List<MethodDeclaration> candidates =
                holder.methods.stream().filter(h -> callableWith(h, call)).toList();
            if (candidates.stream()
                .anyMatch(
                    h ->
                        !targetOf(holder, targets, h).isEmpty()
                            || !(sealedClass
                                || h.isPrivate()
                                || h.isStatic()
                                || h.isFinal()
                                || !h.isPublic() && !h.isProtected()))) {
              continue;
            }
            for (MethodDeclaration helper : candidates) {
              if (reach.computeIfAbsent(helper, k -> new LinkedHashSet<>())
                  .addAll(reach.get(caller))) {
                next.add(helper);
              }
            }
          }
        }
        frontier = next;
      }
      return reach;
    }

    /** {@code m} has {@code call}'s name and can take its argument count (varargs included). */
    private static boolean callableWith(MethodDeclaration m, MethodCallExpr call) {
      int params = m.getParameters().size();
      int args = call.getArguments().size();
      return m.getNameAsString().equals(call.getNameAsString())
          && (params == args
              || params > 0
                  && m.getParameter(params - 1).isVarArgs()
                  && args >= params - 1);
    }

    /** The non-static fields and record components {@code info} can use as an adaptee. */
    List<FieldRef> adapteeFields(ClassInfo info) {
      List<FieldRef> result = new ArrayList<>();
      List<String> hierarchy = new ArrayList<>(List.of(info.fqn));
      hierarchy.addAll(transitiveSupertypes(info.fqn));
      for (String fqn : hierarchy) {
        ClassInfo c = classes.get(fqn);
        boolean own = c == info;
        if (c.isInterface) {
          continue;
        }
        for (FieldDeclaration field : c.fields) {
          if (!field.isStatic()
              && (own
                  || field.isPublic()
                  || field.isProtected()
                  || !field.isPrivate()
                      && c.scope.packageName().equals(info.scope.packageName()))) {
            field.getVariables().forEach(v -> result.add(new FieldRef(c, v)));
          }
        }
        if (own) {
          c.components.forEach(v -> result.add(new FieldRef(c, v)));
        }
      }
      return result;
    }

    /** The non-static field {@code name} of {@code owner} or a project supertype, else null. */
    FieldRef fieldNamed(ClassInfo owner, String name) {
      for (ClassInfo c = owner; c != null; c = c.owner) {
        for (FieldRef f : adapteeFields(c)) {
          if (f.variable().getNameAsString().equals(name)) {
            return f;
          }
        }
      }
      return null;
    }

    /**
     * The project type a field or variable of written type {@code type} holds: its resolved
     * type, or the first bound of a type parameter ({@code T extends Legacy}); else {@code null}.
     */
    String adapteeType(ClassInfo context, Type type) {
      if (!type.isClassOrInterfaceType()) {
        return null;
      }
      ClassOrInterfaceType written = type.asClassOrInterfaceType();
      if (written.getScope().isEmpty()) {
        for (ClassInfo c = context; c != null; c = c.owner) {
          ClassOrInterfaceType bound = c.typeParameterBounds.get(written.getNameAsString());
          if (bound != null) {
            return resolve(c, bound);
          }
          if (c.typeParameters.contains(written.getNameAsString())) {
            return null;
          }
        }
      }
      return resolve(context, type);
    }

    /** A JDK utility type: java.lang, java.util (not logging/zip/jar), java.time, java.math. */
    private static boolean isUtilityType(String qualified) {
      return UTILITY_PACKAGES.stream().anyMatch(prefix -> qualified.startsWith(prefix + "."))
          && !LIBRARY_JDK_PACKAGES.stream().anyMatch(prefix -> qualified.startsWith(prefix + "."));
    }

    /**
     * The fully qualified name of a library type written as {@code type}: as written if
     * qualified, else through a single-type import; {@code null} for a project type, a type
     * parameter, an unresolved simple name and the {@link #UTILITY_PACKAGES}.
     */
    String externalType(ClassInfo context, Type type) {
      if (!type.isClassOrInterfaceType() || resolve(context, type) != null) {
        return null;
      }
      ClassOrInterfaceType written = type.asClassOrInterfaceType();
      String name = written.getNameWithScope();
      String qualified = null;
      if (written.getScope().isPresent()) {
        String root = name.substring(0, name.indexOf('.'));
        for (String imp : context.scope.imports()) {
          if (!imp.endsWith(".*") && imp.endsWith("." + root)) {
            qualified = imp + name.substring(root.length());
          }
        }
        // Written fully qualified: its first segment is a package, not a type.
        if (qualified == null && Character.isLowerCase(root.charAt(0))) {
          qualified = name;
        }
      } else {
        for (ClassInfo c = context; c != null; c = c.owner) {
          if (c.typeParameters.contains(name)) {
            return null;
          }
        }
        for (String imp : context.scope.imports()) {
          if (!imp.endsWith(".*") && imp.endsWith("." + name)) {
            qualified = imp;
          }
        }
      }
      if (qualified == null) {
        return null;
      }
      return qualified.indexOf('.') < 0 || isUtilityType(qualified) ? null : qualified;
    }

    /** Project type → the lambdas and method references whose target type it is. */
    Map<String, Set<String>> lambdaImplementors() {
      if (lambdaImplementors == null) {
        lambdaImplementors = new LinkedHashMap<>();
        for (FunctionalImpl f : functions) {
          String target = lambdaTarget(f.expr(), f.owner());
          if (target != null) {
            lambdaImplementors.computeIfAbsent(target, k -> new LinkedHashSet<>()).add(f.name());
          }
        }
      }
      return lambdaImplementors;
    }

    /**
     * The project type a lambda or method reference implements, read off its context without
     * type inference: a cast, a declared variable or field, an assignment to one, a {@code
     * return} from a method, or an argument of a project constructor ({@code new}, {@code
     * this(..)}, {@code super(..)}) or of an unqualified/{@code this.} method call, when every
     * same-arity candidate declares the same parameter type. Anything else (a qualified call's
     * argument, a nested lambda's body, {@code var}) is {@code null}.
     */
    String lambdaTarget(Expression fn, ClassInfo owner) {
      Node child = fn;
      Node parent = fn.getParentNode().orElse(null);
      while (parent instanceof EnclosedExpr
          || parent instanceof ConditionalExpr c && c.getCondition() != child) {
        child = parent;
        parent = parent.getParentNode().orElse(null);
      }
      if (parent instanceof CastExpr cast) {
        return resolve(owner, cast.getType());
      }
      if (parent instanceof VariableDeclarator v) {
        return resolve(owner, v.getType());
      }
      if (parent instanceof ReturnStmt) {
        Node n = parent;
        while (n != null && !(n instanceof MethodDeclaration) && !(n instanceof LambdaExpr)) {
          n = n.getParentNode().orElse(null);
        }
        return n instanceof MethodDeclaration m
                && m.getTypeParameters().stream()
                    .noneMatch(t -> t.getNameAsString().equals(m.getType().asString()))
            ? resolve(owner, m.getType())
            : null;
      }
      if (parent instanceof AssignExpr a && a.getValue() == child) {
        return assignedType(a.getTarget(), owner);
      }
      if (parent instanceof ObjectCreationExpr creation) {
        String created = resolve(owner, creation.getType());
        return created == null
            ? null
            : parameterType(
                classes.get(created),
                classes.get(created).constructors,
                argumentIndex(creation.getArguments(), child),
                creation.getArguments().size());
      }
      if (parent instanceof ExplicitConstructorInvocationStmt call) {
        ClassInfo self = enclosingClass(call);
        ClassInfo target = self;
        if (self != null && !call.isThis()) {
          target =
              self.supertypes.stream()
                  .map(classes::get)
                  .filter(c -> c != null && !c.isInterface)
                  .findFirst()
                  .orElse(null);
        }
        return target == null
            ? null
            : parameterType(
                target,
                target.constructors,
                argumentIndex(call.getArguments(), child),
                call.getArguments().size());
      }
      if (parent instanceof EnumConstantDeclaration constant) {
        ClassInfo enumInfo = enclosingClass(constant);
        return enumInfo == null
            ? null
            : parameterType(
                enumInfo,
                enumInfo.constructors,
                argumentIndex(constant.getArguments(), child),
                constant.getArguments().size());
      }
      if (parent instanceof MethodCallExpr call
          && argumentIndex(call.getArguments(), child) >= 0
          && call.getScope().map(sc -> sc instanceof ThisExpr).orElse(true)) {
        int index = argumentIndex(call.getArguments(), child);
        int arity = call.getArguments().size();
        String callName = call.getNameAsString();
        // The innermost enclosing class with a member of that name decides (JLS §15.12.1).
        for (ClassInfo scope = owner; scope != null; scope = scope.owner) {
          List<String> hierarchy = new ArrayList<>(List.of(scope.fqn));
          hierarchy.addAll(transitiveSupertypes(scope.fqn));
          boolean found = false;
          Set<String> types = new LinkedHashSet<>();
          for (String fqn : hierarchy) {
            ClassInfo c = classes.get(fqn);
            List<MethodDeclaration> sameArity =
                c.methods.stream()
                    .filter(m -> m.getNameAsString().equals(callName))
                    .filter(m -> m.getParameters().size() == arity)
                    .toList();
            found |= c.methods.stream().anyMatch(m -> m.getNameAsString().equals(callName));
            if (!sameArity.isEmpty()) {
              types.add(String.valueOf(parameterType(c, sameArity, index, arity)));
            }
          }
          if (found) {
            return types.size() == 1 && !types.contains("null") ? types.iterator().next() : null;
          }
        }
        return null;
      }
      return null;
    }

    /** Position of {@code child} among {@code arguments}, by identity (nodes compare by value). */
    private static int argumentIndex(NodeList<Expression> arguments, Node child) {
      for (int i = 0; i < arguments.size(); i++) {
        if (arguments.get(i) == child) {
          return i;
        }
      }
      return -1;
    }

    /** The type of the local, or of the field of {@code owner}, that {@code target} names. */
    private String assignedType(Expression target, ClassInfo owner) {
      String name;
      if (target instanceof NameExpr n) {
        name = n.getNameAsString();
        Node callable = target;
        while (callable != null
            && !(callable instanceof MethodDeclaration)
            && !(callable instanceof ConstructorDeclaration)) {
          callable = callable.getParentNode().orElse(null);
        }
        if (callable != null) {
          Optional<VariableDeclarator> local =
              callable.findFirst(VariableDeclarator.class, v -> v.getNameAsString().equals(name));
          if (local.isPresent()) {
            return resolve(owner, local.get().getType());
          }
          if (shadowedAt(n)) {
            return null;
          }
        }
      } else if (target instanceof FieldAccessExpr fa
          && (fa.getScope() instanceof ThisExpr || fa.getScope() instanceof SuperExpr)) {
        name = fa.getNameAsString();
      } else {
        return null;
      }
      List<String> hierarchy = new ArrayList<>(List.of(owner.fqn));
      hierarchy.addAll(transitiveSupertypes(owner.fqn));
      for (String fqn : hierarchy) {
        ClassInfo c = classes.get(fqn);
        for (FieldDeclaration field : c.fields) {
          for (VariableDeclarator var : field.getVariables()) {
            if (var.getNameAsString().equals(name)) {
              return resolve(c, var.getType());
            }
          }
        }
      }
      return null;
    }

    /**
     * Parameter {@code index}'s project type when every candidate of {@code arity} declares the
     * same one (varargs positions excluded); {@code null} otherwise.
     */
    private String parameterType(
        ClassInfo declaring,
        List<? extends com.github.javaparser.ast.body.CallableDeclaration<?>> candidates,
        int index,
        int arity) {
      if (index < 0) {
        return null;
      }
      Set<String> types = new LinkedHashSet<>();
      for (var candidate : candidates) {
        NodeList<Parameter> params = candidate.getParameters();
        if (params.size() != arity || params.get(index).isVarArgs()) {
          continue;
        }
        types.add(String.valueOf(resolve(declaring, params.get(index).getType())));
      }
      return types.size() == 1 && !types.contains("null") ? types.iterator().next() : null;
    }

    /** The parsed class whose body directly declares {@code node}'s enclosing member. */
    private ClassInfo enclosingClass(Node node) {
      Optional<Node> parent = node.getParentNode();
      while (parent.isPresent()) {
        ClassInfo info = byNode.get(parent.get());
        if (info != null) {
          return info;
        }
        parent = parent.get().getParentNode();
      }
      return null;
    }

    Set<String> subtypes(String fqn) {
      return subtypes.getOrDefault(fqn, Set.of());
    }

    Set<String> transitiveSubtypes(String fqn) {
      return closure(fqn, this::subtypes);
    }

    Set<String> transitiveSupertypes(String fqn) {
      return supertypeClosures.computeIfAbsent(
          fqn,
          start ->
              closure(start, f -> classes.containsKey(f) ? classes.get(f).supertypes : Set.of()));
    }

    boolean isSubtype(String sub, String sup) {
      return transitiveSupertypes(sub).contains(sup);
    }

    private static Set<String> closure(String start, Function<String, Set<String>> next) {
      Set<String> result = new LinkedHashSet<>();
      Deque<String> queue = new ArrayDeque<>(next.apply(start));
      while (!queue.isEmpty()) {
        String f = queue.poll();
        if (result.add(f)) {
          queue.addAll(next.apply(f));
        }
      }
      return result;
    }

    /** The project type a {@code new} expression creates: its anonymous class, or the named one. */
    String createdType(ObjectCreationExpr creation) {
      String anonymous = anonymousFqn.get(creation);
      return anonymous != null ? anonymous : resolve(owner(creation), creation.getType());
    }

    /** The project element type of a collection- or array-typed field, or {@code null}. */
    String elementType(ClassInfo context, Type type) {
      if (type.isArrayType()) {
        return resolve(context, type.asArrayType().getComponentType());
      }
      if (!type.isClassOrInterfaceType()
          || !isJdkType(context, null, type.asClassOrInterfaceType(), COLLECTION_TYPES)) {
        return null;
      }
      return type.asClassOrInterfaceType()
          .getTypeArguments()
          .filter(args -> !args.isEmpty())
          .map(args -> resolve(context, args.get(0)))
          .orElse(null);
    }

    /** Distinct project types (other than {@code info}) named anywhere in its own body. */
    Set<String> referencedTypes(ClassInfo info) {
      Set<String> refs = new LinkedHashSet<>();
      for (ClassOrInterfaceType t :
          info.node.findAll(ClassOrInterfaceType.class, t -> owner(t) == info)) {
        String fqn = resolve(info, t);
        if (fqn != null && !fqn.equals(info.fqn)) {
          refs.add(fqn);
        }
      }
      return refs;
    }

    /** {@link #resolveName} for a written type; {@code null} for primitives, arrays, wildcards. */
    String resolve(ClassInfo context, Type type) {
      if (context == null || !type.isClassOrInterfaceType()) {
        return null;
      }
      return resolveName(context, type.asClassOrInterfaceType().getNameWithScope(), null);
    }

    /**
     * Java's type-name lookup (JLS §6.4.1, §6.5.5), restricted to parsed types, as in {@code
     * chc.changes.DispatchResolver}. A fully qualified name is taken as-is. Otherwise the first
     * segment is a simple name: (0) a type parameter of the class or an enclosing class shadows
     * everything, (1) a member type of the class or an enclosing class, declared or inherited
     * from a supertype (JLS §8.5), innermost class first, (2) a single-type import, (3) the same
     * package, (4) an on-demand import. Each further segment is a member type, declared or
     * inherited, of the type before it ({@code AbstractChannel.Unsafe} where {@code Unsafe} is
     * declared in {@code Channel}). {@code header} is the class whose {@code extends}/{@code
     * implements} clause is being resolved: none of its own members are in scope there.
     */
    String resolveName(ClassInfo context, String name, ClassInfo header) {
      if (classes.containsKey(name)) {
        return name;
      }
      String[] segments = name.split("\\.");
      String type = resolveSimpleName(context, segments[0], header);
      for (int i = 1; type != null && i < segments.length; i++) {
        type = memberType(type, segments[i]);
      }
      return type;
    }

    private String resolveSimpleName(ClassInfo context, String simple, ClassInfo header) {
      for (ClassInfo c = context; c != null; c = c.owner) {
        if (c.typeParameters.contains(simple)) {
          return null;
        }
      }
      for (ClassInfo c = context; c != null; c = c.owner) {
        String member = c == header ? null : memberType(c.fqn, simple);
        if (member != null) {
          return member;
        }
      }
      FileScope scope = context.scope;
      for (String imp : scope.imports()) {
        if (!imp.endsWith(".*") && (imp.equals(simple) || imp.endsWith("." + simple))) {
          // A single-type import shadows the same package, even when it names an external type.
          return classes.containsKey(imp) ? imp : null;
        }
      }
      String inPackage =
          scope.packageName().isEmpty() ? simple : scope.packageName() + "." + simple;
      if (classes.containsKey(inPackage)) {
        return inPackage;
      }
      for (String imp : scope.imports()) {
        if (imp.endsWith(".*")) {
          String candidate = imp.substring(0, imp.length() - 1) + simple;
          if (classes.containsKey(candidate)) {
            return candidate;
          }
        }
      }
      return null;
    }

    /**
     * {@code written}, as written in {@code context} (with {@code header} as in {@link
     * #resolveName}), is one of the JDK types {@code jdkNames} lists by simple name. It is not
     * when it resolves to a project type, or when a single-type import of its simple name comes
     * from outside {@code java.} and {@code javax.}: a project {@code Exception} or {@code Map} is
     * not the JDK type of that name.
     */
    boolean isJdkType(
        ClassInfo context, ClassInfo header, ClassOrInterfaceType written, Set<String> jdkNames) {
      String simple = written.getNameAsString();
      if (!jdkNames.contains(simple)
          || resolveName(context, written.getNameWithScope(), header) != null) {
        return false;
      }
      return written.getScope().isPresent()
          || context.scope.imports().stream()
              .noneMatch(
                  imp ->
                      !imp.endsWith(".*")
                          && imp.endsWith("." + simple)
                          && !imp.startsWith("java.")
                          && !imp.startsWith("javax."));
    }

    /** The member type {@code simple} of {@code type}: declared, else inherited (JLS §8.5). */
    private String memberType(String type, String simple) {
      String declared = type + "." + simple;
      if (classes.containsKey(declared)) {
        return declared;
      }
      for (String sup : transitiveSupertypes(type)) {
        String inherited = sup + "." + simple;
        if (classes.containsKey(inherited)) {
          return inherited;
        }
      }
      return null;
    }
  }
}
