import type { InstanceDetail, NodeRun } from "../api/types";

export const run = (id: string, overrides: Partial<NodeRun> = {}): NodeRun => ({
  id,
  state: "NOT_STARTED",
  attempt: null,
  at: null,
  tacit: false,
  reason: null,
  inputs: {},
  outputs: {},
  lastError: null,
  ...overrides,
});

/** Example 1 of the specification: student (async) then uber (sync), with a condition. */
export const studentThenUber = (study: Partial<NodeRun> = {}, reservation: Partial<NodeRun> = {}): InstanceDetail => ({
  id: "00000000-0000-0000-0000-000000000001",
  workflow: {
    code: "commande-standard",
    version: 1,
    nodes: [
      { id: "etude-financiere", partner: "student", operation: "etude-financiere", mode: "ASYNCHRONOUS", after: [], callbackTimeout: "P3D", maxAttempts: 3, compensation: "annuler-etude", condition: null },
      { id: "reservation-materiel", partner: "uber", operation: "reservation-materiel", mode: "SYNCHRONOUS", after: ["etude-financiere"], callbackTimeout: null, maxAttempts: 3, compensation: "annuler-reservation", condition: "order.status == VALIDEE_JURIDIQUEMENT" },
    ],
  },
  order: { id: "cmd-1", status: "EN_ETUDE", attributes: { prix: "1200.00" } },
  status: "RUNNING",
  startedAt: "2026-11-28T10:00:00Z",
  nextWakeUp: null,
  nodes: [run("etude-financiere", study), run("reservation-materiel", reservation)],
  journal: [],
});
