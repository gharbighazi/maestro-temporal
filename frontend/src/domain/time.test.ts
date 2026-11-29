import { formatDuration, formatRemaining } from "./time";

describe("formatRemaining", () => {
  const now = Date.parse("2026-11-28T10:00:00Z");

  it.each([
    ["2026-12-01T14:00:00Z", "dans 3 j 4 h"],
    ["2026-11-28T12:30:00Z", "dans 2 h 30 min"],
    ["2026-11-28T10:03:12Z", "dans 3 min 12 s"],
    ["2026-11-28T10:00:42Z", "dans 42 s"],
    ["2026-11-28T09:59:59Z", "échéance atteinte"],
  ])("formats %s as %s", (deadline, expected) => {
    expect(formatRemaining(deadline, now)).toBe(expected);
  });
});

describe("formatDuration", () => {
  it.each([
    ["P3D", "3 j"],
    ["PT60S", "60 s"],
    ["PT1H30M", "1 h 30 min"],
    [null, ""],
  ])("formats %s as %s", (iso, expected) => {
    expect(formatDuration(iso)).toBe(expected);
  });
});
