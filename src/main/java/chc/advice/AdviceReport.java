package chc.advice;

import java.util.List;
import java.util.Map;

/** Output of {@code chc advise}: refactoring cards ranked by priority, derived from an audit directory. */
public record AdviceReport(String repo, List<String> predictiveMetrics, List<Card> cards) {

  public record Card(
      String entity,
      String kind,
      List<Diagnosis> diagnoses,
      Evidence evidence,
      List<String> hotspotFlags,
      Balance balance,
      double priority,
      String confidence) {}

  public record Diagnosis(String code, String move) {}

  /** Raw metric values for the entity; null when the audit has no such value for it. */
  public record Evidence(
      Double cbo,
      Double rfc,
      Double lcom,
      Double wmc,
      Double ca,
      Double ce,
      Double publicApiSurface,
      Double vHat,
      Double idcNet,
      Double outDegree,
      Map<String, Double> percentiles) {}

  public record Balance(double strength, double volatility, double distance, double score) {}
}
