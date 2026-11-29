import type { CanonicalNode, InstanceDetail, NodeDefinition, NodeRun, WorkflowDefinition } from "../api/types";

export const studentCanonical: CanonicalNode = {
  code: "student.etude-financiere", partner: "student", operation: "etude-financiere", mode: "ASYNCHRONOUS",
  parameters: ["adresseLivraison", "dateCommande", "prix"], callbackTimeout: "P3D", maxAttempts: 3, compensation: "annuler-etude",
};

export const uberCanonical: CanonicalNode = {
  code: "uber.reservation-materiel", partner: "uber", operation: "reservation-materiel", mode: "SYNCHRONOUS",
  parameters: ["adresseLivraison", "quantite"], callbackTimeout: null, maxAttempts: 3, compensation: "annuler-reservation",
};

export const catalogue: CanonicalNode[] = [studentCanonical, uberCanonical];

export const studyDefinition: NodeDefinition = {
  id: "etude-financiere", partner: "student", operation: "etude-financiere", mode: "ASYNCHRONOUS", after: [],
  callbackTimeout: "P3D", maxAttempts: 3, compensation: "annuler-etude", condition: null,
  canonical: "student.etude-financiere", conditionValue: null, conditionEquals: null,
  inputs: { prix: "order.prix", dateCommande: "order.date", adresseLivraison: "order.adresseLivraison" },
  outcomes: [
    { onStatus: "commande_valide_juridique", onTimeout: false, decision: "CONTINUE", orderStatus: "VALIDEE_JURIDIQUEMENT" },
    { onStatus: "commande_refusee_juridique", onTimeout: false, decision: "STOP", orderStatus: "REFUSEE_JURIDIQUEMENT" },
    { onStatus: null, onTimeout: true, decision: "CONTINUE", orderStatus: "VALIDEE_JURIDIQUEMENT" },
  ],
  orderStatusOnStart: "EN_ETUDE",
};

export const reservationDefinition: NodeDefinition = {
  id: "reservation-materiel", partner: "uber", operation: "reservation-materiel", mode: "SYNCHRONOUS", after: ["etude-financiere"],
  callbackTimeout: null, maxAttempts: 3, compensation: "annuler-reservation", condition: "order.status == VALIDEE_JURIDIQUEMENT",
  canonical: "uber.reservation-materiel", conditionValue: "order.status", conditionEquals: "VALIDEE_JURIDIQUEMENT",
  inputs: { quantite: "order.quantiteMateriel", adresseLivraison: "order.adresseLivraison" },
  outcomes: [{ onStatus: "materiel_reserve", onTimeout: false, decision: "CONTINUE", orderStatus: "MATERIEL_RESERVE" }],
  orderStatusOnStart: null,
};

/** Same content as bootstrap/src/main/resources/workflows/commande-standard-v1.yaml. */
export const standardWorkflow: WorkflowDefinition = {
  code: "commande-standard", version: 1, orderStatusOnFailure: "ANNULEE", orderStatusOnAnomaly: "EN_ANOMALIE",
  nodes: [studyDefinition, reservationDefinition],
};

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
    orderStatusOnFailure: "ANNULEE",
    orderStatusOnAnomaly: "EN_ANOMALIE",
    nodes: [studyDefinition, reservationDefinition],
  },
  order: { id: "cmd-1", status: "EN_ETUDE", attributes: { prix: "1200.00" } },
  status: "RUNNING",
  startedAt: "2026-11-28T10:00:00Z",
  nextWakeUp: null,
  nodes: [run("etude-financiere", study), run("reservation-materiel", reservation)],
  journal: [],
});
