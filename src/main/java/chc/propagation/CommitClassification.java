package chc.propagation;

import chc.changes.AtomicChange;
import java.time.Instant;
import java.util.List;

/**
 * One server commit's verdict for one (client, server) pair: {@link Visibility#EXPOSING} if any
 * of its {@code changes} classifies as exposing (the exposure rule is a disjunction — one exposing change is
 * enough to force the client), {@link Visibility#HIDDEN} otherwise. {@code changes} holds only
 * the changes attributable to this pair's server type — see {@link ChangeClassifier#classifyCommit}.
 */
public record CommitClassification(
    String sha, Instant commitTime, Visibility visibility, List<AtomicChange> changes) {

  public CommitClassification {
    changes = List.copyOf(changes);
  }
}
