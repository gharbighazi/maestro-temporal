export type DiffLine = { kind: "same" | "added" | "removed"; text: string; oldNumber?: number; newNumber?: number };

/** Line diff (longest common subsequence). Workflows are small: the O(n×m) table is fine. */
export function diffLines(before: string, after: string): DiffLine[] {
  const a = before.split("\n");
  const b = after.split("\n");
  const lcs: number[][] = Array.from({ length: a.length + 1 }, () => new Array<number>(b.length + 1).fill(0));
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      lcs[i]![j] = a[i] === b[j] ? lcs[i + 1]![j + 1]! + 1 : Math.max(lcs[i + 1]![j]!, lcs[i]![j + 1]!);
    }
  }
  const result: DiffLine[] = [];
  let i = 0;
  let j = 0;
  while (i < a.length || j < b.length) {
    if (i < a.length && j < b.length && a[i] === b[j]) {
      result.push({ kind: "same", text: a[i]!, oldNumber: i + 1, newNumber: j + 1 });
      i++;
      j++;
    } else if (i < a.length && (j === b.length || lcs[i + 1]![j]! >= lcs[i]![j + 1]!)) {
      // Removals first, as in a usual diff.
      result.push({ kind: "removed", text: a[i]!, oldNumber: i + 1 });
      i++;
    } else {
      result.push({ kind: "added", text: b[j]!, newNumber: j + 1 });
      j++;
    }
  }
  return result;
}

export const diffStats = (lines: DiffLine[]) => ({
  added: lines.filter((l) => l.kind === "added").length,
  removed: lines.filter((l) => l.kind === "removed").length,
});
