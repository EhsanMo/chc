package chc.changes;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.PrintStream;
import java.util.List;

/** Serializes an {@link AtomicChange} list as a single JSON object: total count + one entry per change. */
public final class ChangesSummaryWriter {

  private final ObjectMapper mapper = new ObjectMapper();

  public void write(List<AtomicChange> changes, PrintStream out) throws IOException {
    ObjectNode root = mapper.createObjectNode();
    root.put("total", changes.size());
    ArrayNode items = root.putArray("changes");
    for (AtomicChange change : changes) {
      items.add(describe(change));
    }
    out.println(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root));
  }

  private ObjectNode describe(AtomicChange change) {
    ObjectNode node = mapper.createObjectNode();
    switch (change) {
      case AtomicChange.AddClass c -> node.put("category", "AC").put("type", c.typeFqn());
      case AtomicChange.DeleteClass c -> node.put("category", "DC").put("type", c.typeFqn());
      case AtomicChange.AddMethod c ->
          node.put("category", "AM").put("type", c.typeFqn()).put("member", signature(c.signature()));
      case AtomicChange.DeleteMethod c ->
          node.put("category", "DM").put("type", c.typeFqn()).put("member", signature(c.signature()));
      case AtomicChange.ChangeMethod c -> node
          .put("category", "CM")
          .put("type", c.typeFqn())
          .put("member", signature(c.signature()))
          .put("interfaceAffecting", c.interfaceAffecting());
      case AtomicChange.LookupChange c -> node
          .put("category", "LC")
          .put("runtimeType", c.runtimeType())
          .put("staticType", c.staticType())
          .put("member", signature(c.signature()));
      case AtomicChange.AddField c ->
          node.put("category", "AF").put("type", c.typeFqn()).put("field", c.fieldName());
      case AtomicChange.DeleteField c ->
          node.put("category", "DF").put("type", c.typeFqn()).put("field", c.fieldName());
      case AtomicChange.ChangeFieldInit c ->
          node.put("category", "CFI").put("type", c.typeFqn()).put("field", c.fieldName());
      case AtomicChange.ChangeStaticFieldInit c ->
          node.put("category", "CSFI").put("type", c.typeFqn()).put("field", c.fieldName());
      case AtomicChange.AddInstanceInit c ->
          node.put("category", "AI").put("type", c.typeFqn()).put("index", c.index());
      case AtomicChange.DeleteInstanceInit c ->
          node.put("category", "DI").put("type", c.typeFqn()).put("index", c.index());
      case AtomicChange.ChangeInstanceInit c ->
          node.put("category", "CI").put("type", c.typeFqn()).put("index", c.index());
      case AtomicChange.AddStaticInit c ->
          node.put("category", "ASI").put("type", c.typeFqn()).put("index", c.index());
      case AtomicChange.DeleteStaticInit c ->
          node.put("category", "DSI").put("type", c.typeFqn()).put("index", c.index());
      case AtomicChange.ChangeStaticInit c ->
          node.put("category", "CSI").put("type", c.typeFqn()).put("index", c.index());
    }
    return node;
  }

  private String signature(MethodSignature signature) {
    return signature.name() + "(" + String.join(",", signature.erasedParamTypes()) + ")";
  }
}
