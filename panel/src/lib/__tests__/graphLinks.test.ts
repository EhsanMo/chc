import { shortMethod } from "../graphLinks.js";

describe("shortMethod", () => {
  test("drops the class path and package prefixes of parameter types", () => {
    expect(shortMethod("org.acme.dto.SoftwareHistoryDTO.setClientIp(java.lang.String)")).toBe("setClientIp(String)");
  });

  test("keeps an already short signature and cuts a long one with an ellipsis", () => {
    expect(shortMethod("fill(String, int)")).toBe("fill(String, int)");
    const long = shortMethod("a.B.process(java.lang.String, java.lang.String, java.lang.String, java.lang.String, java.lang.String)");
    expect(long).toHaveLength(44);
    expect(long.endsWith("…")).toBe(true);
  });

  test("a name without parentheses is returned as its last segment", () => {
    expect(shortMethod("a.b.Thing")).toBe("Thing");
  });
});
