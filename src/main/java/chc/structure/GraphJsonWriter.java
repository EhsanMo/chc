package chc.structure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.PrintStream;
import java.util.List;

/**
 * Serializes {@link PairMetrics} as JSONL (one JSON object per line) to a {@link PrintStream}.
 * Only pairs with {@code uses() == true} are meant to be passed in — the caller filters.
 */
public final class GraphJsonWriter {

  private final ObjectMapper mapper = new ObjectMapper();

  public void write(List<PairMetrics> pairs, PrintStream out) throws IOException {
    for (PairMetrics pair : pairs) {
      ObjectNode node = mapper.createObjectNode();
      node.put("client", pair.key().client());
      node.put("server", pair.key().server());
      node.put("uses", pair.uses());
      node.put("usedApiSurfaceSize", pair.usedApiSurface().size());
      node.put("implAccessRatio", pair.implAccessRatio());
      node.put("clientMethodCount", pair.clientMethodCount());
      node.put("sumImplAlpha", pair.sumImplAlpha());
      node.put("sumIfaceAlpha", pair.sumIfaceAlpha());
      node.put("relationshipKind", pair.relationshipKind().name());
      node.put("ca", pair.attributeReferenceCount());
      node.put("cm", pair.methodInvocationCount());
      node.put("mm", pair.methodSitePairs().size());
      node.put("icp", pair.icpWeight());
      IcpSplit icpSplit = IcpSplit.of(pair.relationshipKind(), pair.icpWeight());
      node.put("ihIcp", icpSplit.ihIcp());
      node.put("nihIcp", icpSplit.nihIcp());
      BriandRollup rollup =
          BriandRollup.of(
              pair.relationshipKind(),
              pair.attributeReferenceCount(),
              pair.methodInvocationCount(),
              pair.methodSitePairs().size());
      node.put("acaic", rollup.acaic());
      node.put("acmic", rollup.acmic());
      node.put("ammic", rollup.ammic());
      node.put("ocaic", rollup.ocaic());
      node.put("ocmic", rollup.ocmic());
      node.put("ommic", rollup.ommic());
      node.put("ifcaic", rollup.ifcaic());
      node.put("ifcmic", rollup.ifcmic());
      node.put("ifmmic", rollup.ifmmic());
      node.put("dcaec", rollup.dcaec());
      node.put("dcmec", rollup.dcmec());
      node.put("dmmec", rollup.dmmec());
      node.put("fcaec", rollup.fcaec());
      node.put("fcmec", rollup.fcmec());
      node.put("fmmec", rollup.fmmec());
      node.put("ocaec", rollup.ocaec());
      node.put("ocmec", rollup.ocmec());
      node.put("ommec", rollup.ommec());
      node.put("mpc", pair.mpc());
      node.put("dac", pair.dac());
      node.put("dacPrime", pair.dacPrime());
      ArrayNode dependencyKinds = mapper.createArrayNode();
      pair.dependencyKinds().forEach(kind -> dependencyKinds.add(kind.name()));
      node.set("dependencyKinds", dependencyKinds);
      node.put("instabilityFactor", pair.instabilityFactor());
      out.println(mapper.writeValueAsString(node));
    }
  }
}
