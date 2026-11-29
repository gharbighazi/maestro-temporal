// Mirrors the DTOs of adapters/rest (Dtos.kt).

export type NodeStateCode =
  | "NOT_STARTED"
  | "CALLING"
  | "WAITING_RETRY"
  | "AWAITING_CALLBACK"
  | "SUCCEEDED"
  | "SKIPPED"
  | "FAILED"
  | "ABANDONED"
  | "COMPENSATING"
  | "WAITING_COMPENSATION_RETRY"
  | "COMPENSATED"
  | "COMPENSATION_FAILED";

export type InstanceStatus = "RUNNING" | "STOPPING" | "COMPENSATING" | "COMPLETED" | "STOPPED" | "FAILED" | "IN_ANOMALY";

export interface NodeDefinition {
  id: string;
  partner: string;
  operation: string;
  mode: "SYNCHRONOUS" | "ASYNCHRONOUS";
  after: string[];
  callbackTimeout: string | null;
  maxAttempts: number;
  compensation: string | null;
  condition: string | null;
  canonical: string;
  conditionValue: string | null;
  conditionEquals: string | null;
  inputs: Record<string, string>;
  outcomes: Outcome[];
  orderStatusOnStart: string | null;
}

export type Decision = "CONTINUE" | "STOP" | "FAIL";

export interface Outcome {
  onStatus: string | null;
  onTimeout: boolean;
  decision: Decision;
  orderStatus: string | null;
}

export interface WorkflowDefinition {
  code: string;
  version: number;
  orderStatusOnFailure: string;
  orderStatusOnAnomaly: string;
  nodes: NodeDefinition[];
}

export interface CanonicalNode {
  code: string;
  partner: string;
  operation: string;
  mode: "SYNCHRONOUS" | "ASYNCHRONOUS";
  parameters: string[];
  callbackTimeout: string | null;
  maxAttempts: number;
  compensation: string | null;
}

export interface ValidationResponse {
  valid: boolean;
  errors: string[];
  warnings: string[];
  workflow: WorkflowDefinition | null;
}

export interface InstanceSummary {
  id: string;
  workflow: string;
  version: number;
  orderId: string;
  orderStatus: string;
  status: InstanceStatus;
  startedAt: string;
  nextWakeUp: string | null;
}

export interface NodeRun {
  id: string;
  state: NodeStateCode;
  attempt: number | null;
  /** Deadline, retry date or success date, depending on the state. */
  at: string | null;
  tacit: boolean;
  reason: string | null;
  inputs: Record<string, string>;
  outputs: Record<string, string>;
  lastError: string | null;
}

export interface JournalEntry {
  at: string;
  kind: string;
  node: string | null;
  detail: string;
}

export interface InstanceDetail {
  id: string;
  workflow: WorkflowDefinition;
  order: { id: string; status: string; attributes: Record<string, string> };
  status: InstanceStatus;
  startedAt: string;
  nextWakeUp: string | null;
  nodes: NodeRun[];
  journal: JournalEntry[];
}

export type BehaviourKind = "RESPOND" | "ACCEPT_THEN_CALLBACK" | "ACCEPT_AND_WAIT" | "REJECT" | "FAIL";

export interface SimulatorBehaviour {
  partner: string;
  operation: string;
  kind: BehaviourKind;
  status: string;
  outputs: Record<string, string>;
  callbackDelaySeconds: number;
}

export interface PendingRequest {
  id: string;
  key: { partner: string; operation: string };
  callbackUrl: string;
  body: Record<string, unknown>;
  receivedAt: string;
  callbacksSent: number;
  lastStatus: string | null;
}

export type VersionStatus = "DRAFT" | "PUBLISHED";
export type VersionOrigin = "REPOSITORY_FILE" | "EDITOR";

export interface VersionSummary {
  code: string;
  version: number;
  status: VersionStatus;
  origin: VersionOrigin;
  comment: string;
  createdAt: string | null;
  updatedAt: string | null;
  publishedAt: string | null;
  /** Version used for new orders. */
  current: boolean;
  instances: number;
}

export interface WorkflowHistory {
  code: string;
  current: number | null;
  nextVersion: number;
  versions: VersionSummary[];
}

export interface VersionDetails {
  summary: VersionSummary;
  source: string;
  workflow: WorkflowDefinition | null;
  errors: string[];
}
