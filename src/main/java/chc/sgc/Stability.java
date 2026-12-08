package chc.sgc;

import chc.classmetrics.Abstractness;

/**
 * SGC's stability axis &mdash; Moradi (2014)'s definition: a server is stable by <em>design
 * commitment</em> ("an interface must never change"), never by its historical change rate.
 * Hitz&ndash;Montazeri lists platform classes and interfaces; Moradi (2014) widens it to
 * every abstraction a pattern puts between a client and its variants, which in Java means the
 * interface (headline, {@link #INTERFACE}) or the interface plus abstract classes
 * ({@link #INTERFACE_OR_ABSTRACT}, the sensitivity variant).
 *
 * <p>A server with no class metrics (not parsed, outside the project) is not <em>known</em> to
 * be stable and is graded unstable.
 */
public enum Stability {
  INTERFACE,
  INTERFACE_OR_ABSTRACT;

  public boolean isStable(Abstractness server) {
    if (server == null) {
      return false;
    }
    return switch (this) {
      case INTERFACE -> server == Abstractness.INTERFACE;
      case INTERFACE_OR_ABSTRACT -> server != Abstractness.CONCRETE;
    };
  }
}
