import { run } from "../test/fixtures";
import { isActive, isFinal, nodeLabel } from "./states";

describe("node states", () => {
  it("distinguishes a tacit success", () => {
    expect(nodeLabel(run("a", { state: "SUCCEEDED", tacit: true }))).toBe("Succès tacite");
    expect(nodeLabel(run("a", { state: "SUCCEEDED" }))).toBe("Succès");
  });

  it("considers a node waiting for a callback or a retry as active", () => {
    expect(isActive("AWAITING_CALLBACK")).toBe(true);
    expect(isActive("WAITING_RETRY")).toBe(true);
    expect(isActive("SUCCEEDED")).toBe(false);
  });

  it("knows the final instance statuses", () => {
    expect(isFinal("COMPLETED")).toBe(true);
    expect(isFinal("IN_ANOMALY")).toBe(true);
    expect(isFinal("COMPENSATING")).toBe(false);
  });
});
