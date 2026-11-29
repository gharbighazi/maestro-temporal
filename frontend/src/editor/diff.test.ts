import { diffLines, diffStats } from "./diff";

describe("diffLines", () => {
  it("shows what changed between two versions", () => {
    const before = "code: commande\nversion: 1\nnodes:\n  - id: a";
    const after = "code: commande\nversion: 2\nnodes:\n  - id: a\n  - id: b";

    const lines = diffLines(before, after);

    expect(lines.map((l) => `${l.kind === "same" ? " " : l.kind === "added" ? "+" : "-"}${l.text}`)).toEqual([
      " code: commande",
      "-version: 1",
      "+version: 2",
      " nodes:",
      "   - id: a",
      "+  - id: b",
    ]);
    expect(diffStats(lines)).toEqual({ added: 2, removed: 1 });
  });

  it("finds no difference between identical texts", () => {
    expect(diffStats(diffLines("a\nb", "a\nb"))).toEqual({ added: 0, removed: 0 });
  });
});
