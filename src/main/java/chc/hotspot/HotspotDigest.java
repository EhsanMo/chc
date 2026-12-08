package chc.hotspot;

import chc.classmetrics.ClassMetrics;
import chc.history.Transaction;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ranked, additive view over {@link HotspotDetector}'s findings: one {@link HotspotDigestEntry}
 * per entity that any finding names. Carries counts only, no score or weighting.
 *
 * <p>Sort order: distinct flag count DESC, then coChangeSupport DESC (null last), then
 * findingCount DESC, then entity ASC.
 */
public final class HotspotDigest {

  private HotspotDigest() {}

  private static final Comparator<HotspotDigestEntry> RANKING =
      Comparator.comparingInt((HotspotDigestEntry e) -> e.flags().size())
          .reversed()
          .thenComparing(
              HotspotDigestEntry::coChangeSupport,
              Comparator.nullsLast(Comparator.<Integer>reverseOrder()))
          .thenComparing(Comparator.comparingInt(HotspotDigestEntry::findingCount).reversed())
          .thenComparing(HotspotDigestEntry::entity);

  public static List<HotspotDigestEntry> build(
      List<HotspotFinding> findings, List<ClassMetrics> classMetrics, List<Transaction> survivors) {
    Map<String, ClassMetrics> classes = new HashMap<>();
    for (ClassMetrics cm : classMetrics) {
      classes.put(cm.classFqn(), cm);
    }
    Map<HotspotDetector.UnorderedPair, Integer> coChange =
        HotspotDetector.countCoChanges(survivors);

    Map<String, List<HotspotFinding>> byEntity = new LinkedHashMap<>();
    Set<String> packages = new HashSet<>();
    for (HotspotFinding finding : findings) {
      for (String member : finding.members()) {
        byEntity.computeIfAbsent(member, k -> new ArrayList<>()).add(finding);
        if (finding.type() == HotspotType.PACKAGE_CYCLE) {
          packages.add(member);
        }
      }
    }

    List<HotspotDigestEntry> entries = new ArrayList<>();
    for (Map.Entry<String, List<HotspotFinding>> row : byEntity.entrySet()) {
      String entity = row.getKey();
      List<HotspotFinding> own = row.getValue();
      EnumSet<HotspotType> flags = EnumSet.noneOf(HotspotType.class);
      for (HotspotFinding finding : own) {
        flags.add(finding.type());
      }
      boolean isPackage = packages.contains(entity);
      ClassMetrics metrics = classes.get(entity);
      entries.add(
          new HotspotDigestEntry(
              entity,
              List.copyOf(flags),
              own.size(),
              isPackage ? null : maxSupport(entity, own, coChange),
              isPackage || metrics == null ? null : metrics.ca()));
    }
    entries.sort(RANKING);
    return List.copyOf(entries);
  }

  private static Integer maxSupport(
      String entity,
      List<HotspotFinding> own,
      Map<HotspotDetector.UnorderedPair, Integer> coChange) {
    Integer best = null;
    for (HotspotFinding finding : own) {
      for (String other : finding.members()) {
        if (other.equals(entity)) {
          continue;
        }
        Integer count = coChange.get(new HotspotDetector.UnorderedPair(entity, other));
        if (count != null && (best == null || count > best)) {
          best = count;
        }
      }
    }
    return best;
  }
}
