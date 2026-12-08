package chc.hotspot;

/** The five hotspot flags (Mo et al., WICSA'15) — see {@link HotspotDetector}. */
public enum HotspotType {
  UNSTABLE_INTERFACE,
  MODULARITY_VIOLATION,
  CROSSING,
  CLIQUE,
  PACKAGE_CYCLE
}
