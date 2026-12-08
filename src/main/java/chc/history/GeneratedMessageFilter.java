package chc.history;

import java.util.List;
import java.util.Locale;

/** Drops commits whose message flags them as generated or a mass migration, not a hand-authored change. */
public final class GeneratedMessageFilter implements TransactionFilter {

  private static final List<String> KEYWORDS =
      List.of(
          "generated",
          "auto-generated",
          "regenerate",
          "codegen",
          "mass rename",
          "mass migration",
          "reformat",
          "@generated",
          "do not edit");

  @Override
  public String name() {
    return "generated-or-mass-migration-message";
  }

  @Override
  public boolean keep(Transaction transaction, FilterContext context) {
    String message = transaction.message().toLowerCase(Locale.ROOT);
    return KEYWORDS.stream().noneMatch(message::contains);
  }
}
