package chc.validate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** Serializes a {@link ValidationReport} as a single JSON file. NaN scores (insufficient
 * data — a predictor with no variance, or no survivor commits) are written as {@code null},
 * not the non-standard JSON {@code NaN} literal. */
public final class ValidationJsonWriter {

  private final ObjectMapper mapper = new ObjectMapper();

  public void write(ValidationReport report, Path outFile) throws IOException {
    ObjectNode root = mapper.createObjectNode();

    ObjectNode slocBaseline = root.putObject("slocBaseline");
    slocBaseline.put("beatsSloc", report.slocBaseline().beatsSloc());
    ArrayNode predictors = slocBaseline.putArray("predictors");
    for (PredictorScore score : report.slocBaseline().predictors()) {
      ObjectNode node = predictors.addObject();
      node.put("name", score.name());
      putDoubleOrNull(node, "rho", score.rho());
      putDoubleOrNull(node, "auc", score.auc());
      node.put("n", score.n());
    }

    CalibrationReport calibration = report.calibration();
    ObjectNode calibrationNode = root.putObject("calibration");
    putConstant(calibrationNode, "rho", calibration.rho(), calibration.rhoVerdict());
    putConstant(calibrationNode, "sigma", calibration.sigma(), calibration.sigmaVerdict());
    putConstant(calibrationNode, "gamma", calibration.gamma(), calibration.gammaVerdict());

    ObjectNode sensitivity = root.putObject("thresholdSensitivity");
    for (Map.Entry<WindowPair, Double> entry : report.sensitivity().correlations().entrySet()) {
      String key = windowLabel(entry.getKey().shorter()) + "-" + windowLabel(entry.getKey().longer());
      putDoubleOrNull(sensitivity, key, entry.getValue());
    }

    mapper.writerWithDefaultPrettyPrinter().writeValue(outFile.toFile(), root);
  }

  private void putConstant(ObjectNode node, String name, double value, CalibrationReport.Verdict verdict) {
    ObjectNode constant = node.putObject(name);
    putDoubleOrNull(constant, "value", value);
    constant.put("verdict", verdict.name());
  }

  private void putDoubleOrNull(ObjectNode node, String field, double value) {
    if (Double.isNaN(value)) {
      node.putNull(field);
    } else {
      node.put(field, value);
    }
  }

  private String windowLabel(Duration window) {
    return window.toDays() + "d";
  }
}
