package chc.hotspot;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * One occurrence of a {@link HotspotType}, naming the fully-qualified classes/packages involved.
 * {@code members} is sorted, so iteration order is deterministic regardless of the caller.
 */
public record HotspotFinding(HotspotType type, Set<String> members) {
  public HotspotFinding {
    members = Collections.unmodifiableSet(new TreeSet<>(members));
  }
}
