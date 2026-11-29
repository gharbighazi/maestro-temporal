import { Document, isMap, isSeq, visit } from "yaml";
import type { CanonicalNode, Decision, WorkflowDefinition } from "../api/types";
import { layoutGraph } from "../domain/layout";

/** Workflow being edited. Mirrors the YAML definition language, plus the position of each node on screen. */
export interface DraftWorkflow {
  code: string;
  version: number;
  orderStatusOnFailure: string;
  orderStatusOnAnomaly: string;
  nodes: DraftNode[];
}

export interface DraftNode {
  id: string;
  canonical: string;
  position: { x: number; y: number };
  after: string[];
  /** Empty value = no condition. */
  condition: { value: string; equals: string };
  orderStatusOnStart: string;
  inputs: Record<string, string>;
  outcomes: DraftOutcome[];
}

export interface DraftOutcome {
  trigger: "status" | "timeout";
  status: string;
  decision: Decision;
  orderStatus: string;
}

export const emptyDraft = (): DraftWorkflow => ({
  code: "nouveau-workflow",
  version: 1,
  orderStatusOnFailure: "ANNULEE",
  orderStatusOnAnomaly: "EN_ANOMALIE",
  nodes: [],
});

/** A free node id derived from the operation name: `livraison`, `livraison-2`… */
export function uniqueNodeId(draft: DraftWorkflow, base: string): string {
  const taken = new Set(draft.nodes.map((n) => n.id));
  if (!taken.has(base)) return base;
  let index = 2;
  while (taken.has(`${base}-${index}`)) index++;
  return `${base}-${index}`;
}

/** New node: every parameter is read from the order attribute of the same name, and success continues. */
export function newNode(draft: DraftWorkflow, canonical: CanonicalNode, position: { x: number; y: number }): DraftNode {
  return {
    id: uniqueNodeId(draft, canonical.operation),
    canonical: canonical.code,
    position,
    after: [],
    condition: { value: "", equals: "" },
    orderStatusOnStart: "",
    inputs: Object.fromEntries(canonical.parameters.map((p) => [p, `order.${p}`])),
    outcomes: [{ trigger: "status", status: "", decision: "CONTINUE", orderStatus: "" }],
  };
}

/** Opens a workflow in the editor (same code and version), laid out from left to right. */
export function fromDefinition(definition: WorkflowDefinition): DraftWorkflow {
  const positions = layoutGraph(definition.nodes);
  return {
    code: definition.code,
    version: definition.version,
    orderStatusOnFailure: definition.orderStatusOnFailure,
    orderStatusOnAnomaly: definition.orderStatusOnAnomaly,
    nodes: definition.nodes.map((node) => ({
      id: node.id,
      canonical: node.canonical,
      position: positions.get(node.id) ?? { x: 0, y: 0 },
      after: [...node.after],
      condition: { value: node.conditionValue ?? "", equals: node.conditionEquals ?? "" },
      orderStatusOnStart: node.orderStatusOnStart ?? "",
      inputs: { ...node.inputs },
      outcomes: node.outcomes.map((o) => ({
        trigger: o.onTimeout ? "timeout" : "status",
        status: o.onStatus ?? "",
        decision: o.decision,
        orderStatus: o.orderStatus ?? "",
      })),
    })),
  };
}

/** Renames a node and keeps every reference to it consistent (edges and `nodes.<id>.<output>` inputs). */
export function renameNode(draft: DraftWorkflow, oldId: string, newId: string): DraftWorkflow {
  const rewrite = (source: string) => source.replace(new RegExp(`^nodes\\.${escape(oldId)}\\.`), `nodes.${newId}.`);
  return {
    ...draft,
    nodes: draft.nodes.map((node) => ({
      ...node,
      id: node.id === oldId ? newId : node.id,
      after: node.after.map((a) => (a === oldId ? newId : a)),
      inputs: Object.fromEntries(Object.entries(node.inputs).map(([k, v]) => [k, rewrite(v)])),
      condition: { ...node.condition, value: rewrite(node.condition.value) },
    })),
  };
}

export function removeNode(draft: DraftWorkflow, id: string): DraftWorkflow {
  return {
    ...draft,
    nodes: draft.nodes.filter((n) => n.id !== id).map((n) => ({ ...n, after: n.after.filter((a) => a !== id) })),
  };
}

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

// ---------------------------------------------------------------------------------------------- export

/** The workflow in the definition language (kebab-case keys, same order as the hand-written files). */
export function toDocument(draft: DraftWorkflow): Record<string, unknown> {
  return {
    code: draft.code,
    version: draft.version,
    "order-status-on-failure": draft.orderStatusOnFailure,
    "order-status-on-anomaly": draft.orderStatusOnAnomaly,
    nodes: draft.nodes.map((node) => {
      const result: Record<string, unknown> = { id: node.id, canonical: node.canonical };
      if (node.after.length > 0) result.after = [...node.after];
      if (node.condition.value.trim()) result.condition = { value: node.condition.value.trim(), equals: node.condition.equals.trim() };
      if (node.orderStatusOnStart.trim()) result["order-status-on-start"] = node.orderStatusOnStart.trim();
      result.inputs = { ...node.inputs };
      result.outcomes = node.outcomes.map((o) => {
        const outcome: Record<string, unknown> = o.trigger === "timeout" ? { "on-timeout": true } : { "on-status": o.status.trim() };
        outcome.decision = o.decision;
        if (o.orderStatus.trim()) outcome["order-status"] = o.orderStatus.trim();
        return outcome;
      });
      return result;
    }),
  };
}

const YAML_HEADER = " Généré par l'éditeur visuel de Maestro.";

export function toYaml(draft: DraftWorkflow): string {
  const document = new Document(toDocument(draft));
  document.commentBefore = YAML_HEADER;
  // Short structures on one line, like the hand-written files: after: [a, b], condition: { value: …, equals: … }
  visit(document, {
    Pair(_, pair) {
      const key = String((pair.key as { value?: unknown })?.value ?? "");
      if ((key === "after" && isSeq(pair.value)) || (key === "condition" && isMap(pair.value))) pair.value.flow = true;
    },
  });
  return document.toString({ lineWidth: 0 });
}

export const toJson = (draft: DraftWorkflow): string => JSON.stringify(toDocument(draft), null, 2);
