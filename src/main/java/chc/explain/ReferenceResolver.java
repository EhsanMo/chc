package chc.explain;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.SuperExpr;
import com.github.javaparser.ast.expr.SwitchExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.expr.TypeExpr;
import com.github.javaparser.ast.expr.TypePatternExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithParameters;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.SwitchEntry;
import com.github.javaparser.ast.stmt.SwitchStmt;
import com.github.javaparser.ast.stmt.TryStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Type-resolved matching for {@code chc explain}: matching is type-resolved wherever the
 * parser resolves the receiver to the server; token-only matches are counted apart.
 *
 * <p>Resolution is file-local plus the repository at the same revision. A reference's receiver is
 * resolved from its declared type (field, parameter, local, pattern variable, {@code new},
 * cast, static type name); an unqualified call or name resolves to the innermost enclosing type
 * that declares it, or to the server when an enclosing type extends or implements the server
 * (directly or through types whose source is in the repository at that revision) or statically
 * imports it. A method call whose argument count cannot match the changed signature is another
 * overload. A receiver the file does not type (a call chain, an untyped lambda parameter,
 * {@code var} without {@code new}) is {@link Verdict#UNRESOLVED}: it still counts, as today's token
 * match did, and is flagged. If the file does not parse at all, every token hit is unresolved.
 *
 * <p>Known limit: overloads with the same argument count are not told apart (no argument types).
 */
final class ReferenceResolver {

  enum Kind {
    METHOD,
    FIELD,
    CONSTRUCTOR,
    ANY
  }

  enum Verdict {
    SERVER,
    UNRESOLVED,
    OTHER
  }

  /** Line numbers (1-based) of a name's occurrences in one file, split by what they resolve to. */
  record Hits(Set<Integer> server, Set<Integer> unresolved, Set<Integer> token) {

    static final Hits NONE = new Hits(Set.of(), Set.of(), Set.of());

    boolean reached() {
      return !server.isEmpty() || !unresolved.isEmpty();
    }

    boolean onlyUnresolved() {
      return server.isEmpty() && !unresolved.isEmpty();
    }

    Set<Integer> resolved() {
      Set<Integer> all = new TreeSet<>(server);
      all.addAll(unresolved);
      return all;
    }
  }

  private static final int MAX_SUPERTYPE_DEPTH = 8;

  private final RepoReader reader;
  private final JavaParser parser;
  private final Map<String, Optional<CompilationUnit>> units = new HashMap<>();
  private final Map<String, Hits> hits = new HashMap<>();
  private final Map<String, Boolean> subtypes = new HashMap<>();

  ReferenceResolver(RepoReader reader) {
    this.reader = reader;
    ParserConfiguration configuration = new ParserConfiguration();
    configuration.setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
    this.parser = new JavaParser(configuration);
  }

  /**
   * Occurrences of {@code member} in the file at {@code path} at {@code sha}. {@code arity} is the
   * changed method's parameter count, or -1 when unknown; {@code varargs} relaxes it to a minimum.
   */
  Hits hits(
      String sha, String path, String server, String member, Kind kind, int arity, boolean varargs)
      throws IOException {
    if (sha == null || path == null) {
      return Hits.NONE;
    }
    String key = String.join(" ", sha, path, server, member, kind.name(), arity + "", varargs + "");
    Hits cached = hits.get(key);
    if (cached != null) {
      return cached;
    }
    String source = reader.read(sha, path);
    Hits found = Hits.NONE;
    if (source != null) {
      Set<Integer> token = tokenLines(JavaText.code(source), member, server, kind);
      Optional<CompilationUnit> unit = parse(sha, path, source);
      if (unit.isEmpty()) {
        found = new Hits(Set.of(), token, token);
      } else {
        Context context = new Context(sha, unit.get(), server, member, arity, varargs);
        found = context.collect(kind, token);
      }
    }
    hits.put(key, found);
    return found;
  }

  /**
   * The arities of the client's resolved references to {@code member} (server or unresolved
   * verdicts), for the signature-level reach sensitivity (signature-level reach). Empty
   * when the file is missing or does not parse.
   */
  List<Integer> siteArities(String sha, String path, String server, String member, Kind kind)
      throws IOException {
    List<Integer> out = new ArrayList<>();
    if (sha == null || path == null) {
      return out;
    }
    String source = reader.read(sha, path);
    if (source == null) {
      return out;
    }
    Optional<CompilationUnit> unit = parse(sha, path, source);
    if (unit.isEmpty()) {
      return out;
    }
    Context context = new Context(sha, unit.get(), server, member, -1, false);
    for (Occurrence occurrence : context.occurrences(kind)) {
      if (occurrence.line() >= 0 && occurrence.verdict() != Verdict.OTHER) {
        out.add(occurrence.arity());
      }
    }
    return out;
  }

  /**
   * Members named {@code member} that exist on {@code serverFqn} at {@code sha}: declared methods
   * and constructors (the implicit constructor when a class declares none), and methods and fields
   * inherited from repository supertypes. Each callable is {@code "arity|varargs|param types"}.
   * {@code null} when the server's source is not in the repository at {@code sha}.
   */
  Survivors survivors(String sha, String serverFqn, String member) throws IOException {
    String path = reader.pathOf(sha, serverFqn);
    String source = path == null ? null : reader.read(sha, path);
    Optional<CompilationUnit> unit = source == null ? Optional.empty() : parse(sha, path, source);
    if (unit.isEmpty()) {
      return null;
    }
    Optional<TypeDeclaration<?>> type = findType(unit.get(), simpleName(serverFqn));
    if (type.isEmpty()) {
      return null;
    }
    Set<String> callables = new TreeSet<>();
    boolean[] field = {false};
    if (member.equals(simpleName(serverFqn)) && type.get() instanceof ClassOrInterfaceDeclaration c
        && !c.isInterface()) {
      var constructors = c.getConstructors();
      if (constructors.isEmpty()) {
        callables.add("0|false|");
      }
      constructors.forEach(k -> callables.add(signature(k)));
    }
    collectInherited(sha, unit.get(), type.get(), member, callables, field, 0);
    return new Survivors(callables, field[0]);
  }

  record Survivors(Set<String> callables, boolean field) {}

  private void collectInherited(String sha, CompilationUnit unit, TypeDeclaration<?> type, String member,
      Set<String> callables, boolean[] field, int depth) throws IOException {
    if (depth > MAX_SUPERTYPE_DEPTH) {
      return;
    }
    for (MethodDeclaration m : type.getMethods()) {
      if (m.getNameAsString().equals(member)) {
        callables.add(signature(m));
      }
    }
    for (FieldDeclaration f : type.getFields()) {
      for (VariableDeclarator v : f.getVariables()) {
        field[0] |= v.getNameAsString().equals(member);
      }
    }
    if (type instanceof EnumDeclaration e) {
      for (EnumConstantDeclaration k : e.getEntries()) {
        field[0] |= k.getNameAsString().equals(member);
      }
    }
    String pkg = unit.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
    for (ClassOrInterfaceType parent : supertypes(type)) {
      String parentFqn = resolveTypeName(sha, unit, pkg, typeName(parent));
      if (parentFqn == null) {
        continue;
      }
      String path = reader.pathOf(sha, parentFqn);
      String source = path == null ? null : reader.read(sha, path);
      Optional<CompilationUnit> parentUnit = source == null ? Optional.empty() : parse(sha, path, source);
      if (parentUnit.isEmpty()) {
        continue;
      }
      Optional<TypeDeclaration<?>> parentType = findType(parentUnit.get(), simpleName(parentFqn));
      if (parentType.isPresent()) {
        collectInherited(sha, parentUnit.get(), parentType.get(), member, callables, field, depth + 1);
      }
    }
  }

  private static Optional<TypeDeclaration<?>> findType(CompilationUnit unit, String simple) {
    return unit.findAll(TypeDeclaration.class).stream()
        .filter(t -> t.getNameAsString().equals(simple))
        .findFirst()
        .map(t -> (TypeDeclaration<?>) t);
  }

  private static String signature(NodeWithParameters<?> callable) {
    var params = callable.getParameters();
    boolean varargs = !params.isEmpty() && params.get(params.size() - 1).isVarArgs();
    StringBuilder types = new StringBuilder();
    for (Parameter p : params) {
      types.append(types.length() == 0 ? "" : ",").append(p.getType().asString()).append(p.isVarArgs() ? "..." : "");
    }
    return params.size() + "|" + varargs + "|" + types;
  }

  /** Arity of the implicit {@code super()} a subclass makes, or {@link #NO_IMPLICIT_CALL}. */
  private static int implicitSuperArity(ClassOrInterfaceDeclaration type) {
    var constructors = type.getConstructors();
    if (constructors.isEmpty()) {
      return 0;
    }
    for (var k : constructors) {
      boolean explicit = k.getBody().getStatements().stream()
          .anyMatch(st -> st instanceof ExplicitConstructorInvocationStmt);
      if (!explicit) {
        return 0;
      }
    }
    return NO_IMPLICIT_CALL;
  }

  private Optional<CompilationUnit> parse(String sha, String path, String source) {
    return units.computeIfAbsent(
        sha + " " + path,
        k -> {
          ParseResult<CompilationUnit> result = parser.parse(source);
          return result.isSuccessful() ? result.getResult() : Optional.empty();
        });
  }

  /** The name-only token match from before type resolution, kept as the token-only column and as the no-parse fallback. */
  static Set<Integer> tokenLines(String code, String member, String server, Kind kind) {
    Set<Integer> lines = new TreeSet<>();
    if (code == null || member.isEmpty()) {
      return lines;
    }
    String name = Pattern.quote(member);
    Pattern pattern =
        kind == Kind.CONSTRUCTOR
            ? Pattern.compile(
                "\\bnew\\s+" + name + "\\s*[(<]|\\b" + name + "::new\\b|\\bextends\\s+" + name + "\\b")
            : Pattern.compile("\\b" + name + "\\b");
    String[] split = code.split("\\R", -1);
    for (int i = 0; i < split.length; i++) {
      if (pattern.matcher(split[i]).find()) {
        lines.add(i + 1);
      }
    }
    return lines;
  }

  static String simpleName(String fqn) {
    int lastDot = fqn.lastIndexOf('.');
    return lastDot < 0 ? fqn : fqn.substring(lastDot + 1);
  }

  private static String packageOf(String fqn) {
    int lastDot = fqn.lastIndexOf('.');
    return lastDot < 0 ? "" : fqn.substring(0, lastDot);
  }

  /** Whether the repository type {@code fqn} extends or implements {@code server}, transitively. */
  private boolean isSubtype(String sha, String fqn, String server, int depth) throws IOException {
    if (fqn == null || depth > MAX_SUPERTYPE_DEPTH) {
      return false;
    }
    if (fqn.equals(server)) {
      return true;
    }
    String key = sha + " " + fqn + " " + server;
    Boolean cached = subtypes.get(key);
    if (cached != null) {
      return cached;
    }
    subtypes.put(key, false); // cycle guard
    boolean result = false;
    String path = reader.pathOf(sha, fqn);
    String source = path == null ? null : reader.read(sha, path);
    Optional<CompilationUnit> unit = source == null ? Optional.empty() : parse(sha, path, source);
    if (unit.isPresent()) {
      Optional<TypeDeclaration<?>> type =
          unit.get().getTypes().stream()
              .filter(t -> t.getNameAsString().equals(simpleName(fqn)))
              .findFirst()
              .map(t -> (TypeDeclaration<?>) t);
      if (type.isPresent()) {
        String pkg = unit.get().getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
        for (ClassOrInterfaceType parent : supertypes(type.get())) {
          String parentFqn = resolveTypeName(sha, unit.get(), pkg, typeName(parent));
          if (isSubtype(sha, parentFqn, server, depth + 1)) {
            result = true;
            break;
          }
        }
      }
    }
    subtypes.put(key, result);
    return result;
  }

  private static List<ClassOrInterfaceType> supertypes(Node type) {
    List<ClassOrInterfaceType> parents = new ArrayList<>();
    if (type instanceof ClassOrInterfaceDeclaration c) {
      parents.addAll(c.getExtendedTypes());
      parents.addAll(c.getImplementedTypes());
    } else if (type instanceof EnumDeclaration e) {
      parents.addAll(e.getImplementedTypes());
    } else if (type instanceof RecordDeclaration r) {
      parents.addAll(r.getImplementedTypes());
    } else if (type instanceof ObjectCreationExpr o && o.getAnonymousClassBody().isPresent()) {
      parents.add(o.getType());
    }
    return parents;
  }

  /** {@code a.b.C<T>} to {@code a.b.C}. */
  private static String typeName(ClassOrInterfaceType type) {
    return type.getScope().map(s -> typeName(s) + ".").orElse("") + type.getNameAsString();
  }

  /**
   * The FQN a type name denotes in {@code unit}: an explicit import, then the file's own package,
   * then wildcard imports, each accepted only if the repository has that type at {@code sha}.
   * {@code null} for a type outside the repository (the JDK, a library) or a nested type.
   */
  private String resolveTypeName(String sha, CompilationUnit unit, String pkg, String name)
      throws IOException {
    if (name.contains(".")) {
      return reader.pathOf(sha, name) != null ? name : null;
    }
    for (ImportDeclaration imp : unit.getImports()) {
      if (!imp.isStatic() && !imp.isAsterisk() && imp.getNameAsString().endsWith("." + name)) {
        return imp.getNameAsString();
      }
    }
    String samePackage = pkg.isEmpty() ? name : pkg + "." + name;
    if (reader.pathOf(sha, samePackage) != null) {
      return samePackage;
    }
    for (ImportDeclaration imp : unit.getImports()) {
      if (!imp.isStatic() && imp.isAsterisk()) {
        String candidate = imp.getNameAsString() + "." + name;
        if (reader.pathOf(sha, candidate) != null) {
          return candidate;
        }
      }
    }
    return null;
  }

  /** A declaration found for a name: its declared type (absent when untyped) and initializer. */
  private record Declaration(Type type, Expression initializer) {}

  /** One file's resolution against one (server, member). */
  private final class Context {
    private final String sha;
    private final CompilationUnit unit;
    private final String server;
    private final String member;
    private final int arity;
    private final boolean varargs;
    private final String pkg;

    Context(String sha, CompilationUnit unit, String server, String member, int arity, boolean varargs) {
      this.sha = sha;
      this.unit = unit;
      this.server = server;
      this.member = member;
      this.arity = arity;
      this.varargs = varargs;
      this.pkg = unit.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
    }

    Hits collect(Kind kind, Set<Integer> token) throws IOException {
      Set<Integer> onServer = new TreeSet<>();
      Set<Integer> unresolved = new TreeSet<>();
      for (Occurrence occurrence : occurrences(kind)) {
        if (occurrence.line() < 0) {
          continue;
        }
        switch (occurrence.verdict()) {
          case SERVER -> onServer.add(occurrence.line());
          case UNRESOLVED -> unresolved.add(occurrence.line());
          case OTHER -> {}
        }
      }
      unresolved.removeAll(onServer);
      return new Hits(onServer, unresolved, token);
    }

    List<Occurrence> occurrences(Kind kind) throws IOException {
      List<Occurrence> occurrences = new ArrayList<>();
      if (kind == Kind.CONSTRUCTOR) {
        constructorOccurrences(occurrences);
      } else {
        if (kind == Kind.METHOD || kind == Kind.ANY) {
          for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            if (call.getNameAsString().equals(member)) {
              occurrences.add(new Occurrence(line(call.getName()), methodCall(call), call.getArguments().size()));
            }
          }
          for (MethodReferenceExpr ref : unit.findAll(MethodReferenceExpr.class)) {
            if (ref.getIdentifier().equals(member)) {
              occurrences.add(new Occurrence(line(ref), scope(ref.getScope(), ref)));
            }
          }
        }
        if (kind == Kind.FIELD || kind == Kind.ANY) {
          for (FieldAccessExpr access : unit.findAll(FieldAccessExpr.class)) {
            if (access.getNameAsString().equals(member)) {
              occurrences.add(new Occurrence(line(access.getName()), scope(access.getScope(), access)));
            }
          }
          for (NameExpr name : unit.findAll(NameExpr.class)) {
            if (name.getNameAsString().equals(member)) {
              occurrences.add(new Occurrence(line(name), bareName(name)));
            }
          }
        }
      }
      return occurrences;
    }

    private void constructorOccurrences(List<Occurrence> out) throws IOException {
      for (ObjectCreationExpr creation : unit.findAll(ObjectCreationExpr.class)) {
        if (creation.getType().getNameAsString().equals(member)) {
          out.add(new Occurrence(line(creation.getType()), typeVerdict(creation.getType()), creation.getArguments().size()));
        }
      }
      for (MethodReferenceExpr ref : unit.findAll(MethodReferenceExpr.class)) {
        if (ref.getIdentifier().equals("new")
            && ref.getScope() instanceof TypeExpr t
            && t.getType() instanceof ClassOrInterfaceType c
            && c.getNameAsString().equals(member)) {
          out.add(new Occurrence(line(ref), typeVerdict(c)));
        }
      }
      for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
        for (ClassOrInterfaceType parent : type.getExtendedTypes()) {
          if (parent.getNameAsString().equals(member)) {
            out.add(new Occurrence(line(parent), typeVerdict(parent), implicitSuperArity(type)));
          }
        }
      }
      for (ExplicitConstructorInvocationStmt call : unit.findAll(ExplicitConstructorInvocationStmt.class)) {
        if (!call.isThis()) {
          Optional<ClassOrInterfaceDeclaration> owner = call.findAncestor(ClassOrInterfaceDeclaration.class);
          boolean extendsServer = false;
          if (owner.isPresent()) {
            for (ClassOrInterfaceType parent : owner.get().getExtendedTypes()) {
              extendsServer |= typeVerdict(parent) == Verdict.SERVER;
            }
          }
          if (extendsServer) {
            out.add(new Occurrence(line(call), Verdict.SERVER, call.getArguments().size()));
          }
        }
      }
    }

    private Verdict methodCall(MethodCallExpr call) throws IOException {
      if (arity >= 0) {
        int args = call.getArguments().size();
        boolean fits = varargs ? args >= arity - 1 : args == arity;
        if (!fits) {
          return Verdict.OTHER;
        }
      }
      if (call.getScope().isEmpty()) {
        return self(call, true);
      }
      return scope(call.getScope().get(), call);
    }

    /** An unqualified field name: a local, parameter or own field shadows the server's. */
    private Verdict bareName(NameExpr name) throws IOException {
      // A NameExpr that is itself the scope of a call or field access is a variable of its own; it
      // is only a reference to the member when it resolves nowhere closer.
      Declaration local = declaration(member, name);
      if (local != null) {
        return Verdict.OTHER;
      }
      // A switch label names a constant of the selector's type, not of the enclosing class.
      if (name.getParentNode().orElse(null) instanceof SwitchEntry entry
          && entry.getLabels().contains(name)) {
        Node owner = entry.getParentNode().orElse(null);
        Expression selector =
            owner instanceof SwitchStmt stmt
                ? stmt.getSelector()
                : owner instanceof SwitchExpr expr ? expr.getSelector() : null;
        return selector == null ? Verdict.UNRESOLVED : scope(selector, name);
      }
      return self(name, false);
    }

    /**
     * An unqualified reference: the innermost enclosing type that declares the member owns it; an
     * enclosing type that extends or implements the server, or a static import, makes it the
     * server's.
     */
    private Verdict self(Node at, boolean method) throws IOException {
      Node current = at.getParentNode().orElse(null);
      while (current != null) {
        boolean isType =
            current instanceof TypeDeclaration<?>
                || (current instanceof ObjectCreationExpr o && o.getAnonymousClassBody().isPresent());
        if (isType) {
          if (declares(current, method)) {
            return Verdict.OTHER;
          }
          for (ClassOrInterfaceType parent : supertypes(current)) {
            if (typeVerdict(parent) == Verdict.SERVER) {
              return Verdict.SERVER;
            }
          }
          if (current instanceof TypeDeclaration<?> t
              && t.getFullyQualifiedName().map(server::equals).orElse(false)) {
            return Verdict.SERVER;
          }
        }
        current = current.getParentNode().orElse(null);
      }
      for (ImportDeclaration imp : unit.getImports()) {
        if (imp.isStatic()
            && (imp.isAsterisk()
                ? imp.getNameAsString().equals(server)
                : imp.getNameAsString().equals(server + "." + member))) {
          return Verdict.SERVER;
        }
      }
      return Verdict.OTHER;
    }

    private boolean declares(Node type, boolean method) {
      List<BodyDeclaration<?>> members =
          type instanceof TypeDeclaration<?> t
              ? new ArrayList<>(t.getMembers())
              : new ArrayList<>(((ObjectCreationExpr) type).getAnonymousClassBody().orElseThrow());
      for (BodyDeclaration<?> declaration : members) {
        if (method
            && declaration instanceof MethodDeclaration m
            && m.getNameAsString().equals(member)) {
          return true;
        }
        if (!method
            && declaration instanceof FieldDeclaration f
            && f.getVariables().stream().anyMatch(v -> v.getNameAsString().equals(member))) {
          return true;
        }
      }
      if (!method && type instanceof EnumDeclaration e) {
        return e.getEntries().stream().map(EnumConstantDeclaration::getNameAsString).anyMatch(member::equals);
      }
      if (!method && type instanceof RecordDeclaration r) {
        return r.getParameters().stream().map(Parameter::getNameAsString).anyMatch(member::equals);
      }
      return false;
    }

    private Verdict scope(Expression scope, Node at) throws IOException {
      while (scope instanceof EnclosedExpr enclosed) {
        scope = enclosed.getInner();
      }
      if (scope instanceof ThisExpr t) {
        return self(at, at instanceof MethodCallExpr || at instanceof MethodReferenceExpr);
      }
      if (scope instanceof SuperExpr) {
        Optional<ClassOrInterfaceDeclaration> owner = at.findAncestor(ClassOrInterfaceDeclaration.class);
        if (owner.isPresent()) {
          for (ClassOrInterfaceType parent : owner.get().getExtendedTypes()) {
            if (typeVerdict(parent) == Verdict.SERVER) {
              return Verdict.SERVER;
            }
          }
        }
        return Verdict.OTHER;
      }
      if (scope instanceof NameExpr name) {
        Declaration declaration = declaration(name.getNameAsString(), name);
        if (declaration != null) {
          return declarationVerdict(declaration);
        }
        String text = name.getNameAsString();
        return Character.isUpperCase(text.charAt(0)) ? typeName(text) : Verdict.UNRESOLVED;
      }
      if (scope instanceof FieldAccessExpr access) {
        if (access.toString().equals(server)) {
          return Verdict.SERVER;
        }
        if (access.getScope() instanceof ThisExpr) {
          Declaration field = fieldDeclaration(access.getNameAsString(), access);
          return field == null ? Verdict.UNRESOLVED : declarationVerdict(field);
        }
        if (looksLikeQualifiedType(access.toString())) {
          return typeName(access.toString());
        }
        return Verdict.UNRESOLVED;
      }
      if (scope instanceof ObjectCreationExpr creation) {
        return typeVerdict(creation.getType());
      }
      if (scope instanceof CastExpr cast) {
        return typeVerdict(cast.getType());
      }
      if (scope instanceof TypeExpr type) {
        return typeVerdict(type.getType());
      }
      return Verdict.UNRESOLVED;
    }

    private Verdict declarationVerdict(Declaration declaration) throws IOException {
      Type type = declaration.type();
      if (type == null || type.isVarType() || type.isUnknownType()) {
        if (declaration.initializer() instanceof ObjectCreationExpr creation) {
          return typeVerdict(creation.getType());
        }
        return Verdict.UNRESOLVED;
      }
      return typeVerdict(type);
    }

    private Verdict typeVerdict(Type type) throws IOException {
      if (type instanceof ClassOrInterfaceType c) {
        return typeName(ReferenceResolver.typeName(c));
      }
      return Verdict.OTHER;
    }

    /** A type name as written in this file: the server, a repository subtype of it, or other. */
    private Verdict typeName(String name) throws IOException {
      if (name.equals(server)) {
        return Verdict.SERVER;
      }
      // A type nested in this file: judged by its own declared supertypes.
      if (!name.contains(".")) {
        for (TypeDeclaration<?> nested : unit.findAll(TypeDeclaration.class)) {
          if (nested.getNameAsString().equals(name) && !nested.isTopLevelType()) {
            for (ClassOrInterfaceType parent : supertypes(nested)) {
              if (!ReferenceResolver.typeName(parent).equals(name) && typeVerdict(parent) == Verdict.SERVER) {
                return Verdict.SERVER;
              }
            }
            return Verdict.OTHER;
          }
        }
      }
      String fqn = resolveTypeName(sha, unit, pkg, name);
      if (fqn == null) {
        // Not in the repository at this revision. The server always is, unless it is being born or
        // removed here, so a bare match on its simple name with no conflicting import is the server.
        return name.equals(simpleName(server)) && !importsOtherWithSimpleName(name)
            ? Verdict.SERVER
            : Verdict.OTHER;
      }
      return isSubtype(sha, fqn, server, 0) ? Verdict.SERVER : Verdict.OTHER;
    }

    private boolean importsOtherWithSimpleName(String name) {
      return unit.getImports().stream()
          .anyMatch(
              i -> !i.isStatic() && !i.isAsterisk() && i.getNameAsString().endsWith("." + name)
                  && !i.getNameAsString().equals(server));
    }

    /** The nearest declaration of a variable named {@code name} visible from {@code at}. */
    private Declaration declaration(String name, Node at) {
      Node current = at;
      Node child = null;
      while (current != null) {
        Declaration found = declaredIn(current, child, name);
        if (found != null) {
          return found;
        }
        child = current;
        current = current.getParentNode().orElse(null);
      }
      return null;
    }

    private Declaration fieldDeclaration(String name, Node at) {
      Node current = at.getParentNode().orElse(null);
      while (current != null) {
        if (current instanceof TypeDeclaration<?> type) {
          Declaration found = fieldIn(type, name);
          if (found != null) {
            return found;
          }
        }
        current = current.getParentNode().orElse(null);
      }
      return null;
    }

    private Declaration declaredIn(Node node, Node child, String name) {
      if (node instanceof NodeWithParameters<?> callable && !(node instanceof LambdaExpr)) {
        for (Parameter parameter : callable.getParameters()) {
          if (parameter.getNameAsString().equals(name)) {
            return new Declaration(parameter.getType(), null);
          }
        }
      }
      if (node instanceof LambdaExpr lambda) {
        for (Parameter parameter : lambda.getParameters()) {
          if (parameter.getNameAsString().equals(name)) {
            return new Declaration(parameter.getType(), null);
          }
        }
      }
      if (node instanceof CatchClause catchClause && catchClause.getParameter().getNameAsString().equals(name)) {
        return new Declaration(catchClause.getParameter().getType(), null);
      }
      if (node instanceof ForEachStmt forEach) {
        Declaration found = variables(forEach.getVariable(), name);
        if (found != null) {
          return found;
        }
      }
      if (node instanceof ForStmt forStmt) {
        for (Expression init : forStmt.getInitialization()) {
          if (init instanceof VariableDeclarationExpr variables) {
            Declaration found = variables(variables, name);
            if (found != null) {
              return found;
            }
          }
        }
      }
      if (node instanceof TryStmt tryStmt) {
        for (Expression resource : tryStmt.getResources()) {
          if (resource instanceof VariableDeclarationExpr variables) {
            Declaration found = variables(variables, name);
            if (found != null) {
              return found;
            }
          }
        }
      }
      if (node instanceof MethodDeclaration || node instanceof LambdaExpr
          || node instanceof com.github.javaparser.ast.body.ConstructorDeclaration
          || node instanceof com.github.javaparser.ast.body.InitializerDeclaration) {
        // Locals and pattern variables anywhere in this body, nearest body first.
        for (VariableDeclarationExpr variables : node.findAll(VariableDeclarationExpr.class)) {
          Declaration found = variables(variables, name);
          if (found != null) {
            return found;
          }
        }
        for (TypePatternExpr pattern : node.findAll(TypePatternExpr.class)) {
          if (pattern.getNameAsString().equals(name)) {
            return new Declaration(pattern.getType(), null);
          }
        }
      }
      if (node instanceof TypeDeclaration<?> type) {
        return fieldIn(type, name);
      }
      return null;
    }

    private Declaration fieldIn(TypeDeclaration<?> type, String name) {
      for (FieldDeclaration field : type.getFields()) {
        for (VariableDeclarator variable : field.getVariables()) {
          if (variable.getNameAsString().equals(name)) {
            return new Declaration(variable.getType(), variable.getInitializer().orElse(null));
          }
        }
      }
      if (type instanceof RecordDeclaration record) {
        for (Parameter parameter : record.getParameters()) {
          if (parameter.getNameAsString().equals(name)) {
            return new Declaration(parameter.getType(), null);
          }
        }
      }
      if (type instanceof EnumDeclaration e
          && e.getEntries().stream().anyMatch(c -> c.getNameAsString().equals(name))) {
        return new Declaration(new ClassOrInterfaceType(null, e.getNameAsString()), null);
      }
      return null;
    }

    private Declaration variables(VariableDeclarationExpr variables, String name) {
      for (VariableDeclarator variable : variables.getVariables()) {
        if (variable.getNameAsString().equals(name)) {
          return new Declaration(variable.getType(), variable.getInitializer().orElse(null));
        }
      }
      return null;
    }

    private boolean looksLikeQualifiedType(String text) {
      String[] parts = text.split("\\.");
      return parts.length > 1 && Character.isUpperCase(parts[parts.length - 1].charAt(0))
          && Character.isLowerCase(parts[0].charAt(0));
    }
  }

  /**
   * {@code arity}: the reference's argument count; {@link #UNKNOWN_ARITY} when the reference has
   * none (a method reference, a field); {@link #NO_IMPLICIT_CALL} for an {@code extends} clause whose
   * class calls {@code super(...)} or {@code this(...)} explicitly in every constructor.
   */
  private record Occurrence(int line, Verdict verdict, int arity) {
    Occurrence(int line, Verdict verdict) {
      this(line, verdict, UNKNOWN_ARITY);
    }
  }

  static final int UNKNOWN_ARITY = -1;
  static final int NO_IMPLICIT_CALL = -3;

  private static int line(Node node) {
    return node.getRange().map(r -> r.begin.line).orElse(-1);
  }
}
