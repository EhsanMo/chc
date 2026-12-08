package chc.sgc;

import chc.patterns.PatternInstance;
import chc.patterns.PatternRole;
import chc.patterns.PatternType;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Moradi (2014) table 8.3's pattern-based grade upgrade: a server that plays the front-facing role
 * of a shielding GoF pattern caps how bad an edge into it can grade, because the pattern is what
 * absorbs the server's churn.
 *
 * <p><b>Wrapper-side interpretation.</b> The ceiling applies when the <i>server</i> IS the pattern's
 * front-facing class (the adapter, the decorator, the bridge abstraction, the flyweight factory)
 * &mdash; not when the server is the thing being wrapped ({@code ADAPTEE}, {@code COMPONENT},
 * {@code IMPLEMENTOR}). Moradi (2014) (pp. 65&ndash;75) does not settle wrapper-side vs.
 * wrapped-side, so this is a documented interpretive choice, not a sourced rule.
 *
 * <p>Ceilings follow the shield's strength: an adapter/decorator fully re-types its client's view of
 * the server (ceiling 1), while a bridge abstraction or flyweight factory only indirects it (ceiling
 * 2). The shield is keyed on the {@link PatternType} <i>and</i> the {@link PatternRole}, not the role
 * alone: {@code ABSTRACTION} is Bridge's front-facing role today, but Bridge and Strategy already
 * share a detector shape, and a later detector reusing that role under another type must not
 * silently inherit Bridge's ceiling.
 *
 * <p>This never worsens a grade &mdash; it is {@code Math.min}, so an edge already graded better
 * than the ceiling is left alone.
 */
public final class PatternUpgrade {

  /** The one front-facing role that shields, and the ceiling it earns, for a shielding type. */
  private record Shield(PatternRole role, int ceiling) {}

  private static final Map<PatternType, Shield> SHIELD_BY_TYPE = new EnumMap<>(PatternType.class);

  static {
    SHIELD_BY_TYPE.put(PatternType.ADAPTER, new Shield(PatternRole.ADAPTER, 1));
    SHIELD_BY_TYPE.put(PatternType.DECORATOR, new Shield(PatternRole.DECORATOR, 1));
    SHIELD_BY_TYPE.put(PatternType.BRIDGE, new Shield(PatternRole.ABSTRACTION, 2));
    SHIELD_BY_TYPE.put(PatternType.FLYWEIGHT, new Shield(PatternRole.FLYWEIGHT_FACTORY, 2));
  }

  /** No shield: the worst grade the scale allows, so {@code min} is a no-op. */
  private static final int NO_CEILING = SgcProfile.GRADES;

  private final Map<String, Integer> ceilingByServer;

  private PatternUpgrade(Map<String, Integer> ceilingByServer) {
    this.ceilingByServer = ceilingByServer;
  }

  /** Indexes the shielding roles of {@code instances} by class FQN; strongest ceiling wins. */
  public static PatternUpgrade from(Collection<PatternInstance> instances) {
    Map<String, Integer> ceilings = new HashMap<>();
    for (PatternInstance instance : instances) {
      Shield shield = SHIELD_BY_TYPE.get(instance.type());
      if (shield == null) {
        continue;
      }
      for (String fqn : instance.classesFor(shield.role())) {
        ceilings.merge(fqn, shield.ceiling(), Math::min);
      }
    }
    return new PatternUpgrade(Map.copyOf(ceilings));
  }

  /** The best grade an edge into {@code serverFqn} may be capped to, or {@link #NO_CEILING}. */
  public int ceilingFor(String serverFqn) {
    return ceilingByServer.getOrDefault(serverFqn, NO_CEILING);
  }

  /** {@code edgeGrade} capped by {@code serverFqn}'s shield, if it has one. */
  public int upgrade(int edgeGrade, String serverFqn) {
    return Math.min(edgeGrade, ceilingFor(serverFqn));
  }

  /** True when no class carries a shielding role &mdash; {@link #upgrade} is then the identity. */
  public boolean isEmpty() {
    return ceilingByServer.isEmpty();
  }
}
