package chc.patterns;

/**
 * The seven GoF patterns the metric catalogue names, plus ADAPTER, BRIDGE and FLYWEIGHT,
 * added for Moradi (2014)'s table 8.3 grade-upgrade mapping; PROXY is intentionally not
 * detected separately — its minimal structural shape is indistinguishable from DECORATOR's, and
 * table 8.3 grades the two identically anyway. See
 * {@link PatternDetector}.
 */
public enum PatternType {
  SINGLETON,
  FACTORY_METHOD,
  TEMPLATE_METHOD,
  OBSERVER,
  DECORATOR,
  STRATEGY,
  FACADE,
  ADAPTER,
  BRIDGE,
  FLYWEIGHT
}
