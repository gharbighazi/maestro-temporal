import type { InstanceStatus, NodeRun, NodeStateCode } from "../api/types";

export interface Tone {
  label: string;
  /** Classes for a node card or a badge (background, border, text). */
  className: string;
  /** Colour of the dot and of the minimap. */
  dot: string;
}

/*
 * Every colour comes from the design tokens (index.css). Brand tones carry the progress of the engine
 * (orange = working, apricot = waiting, terracotta = compensating); only success and failure use the
 * two semantic tones, so that they are recognised at a glance.
 */
const tone = (label: string, className: string, dot: string): Tone => ({ label, className, dot });

const NEUTRAL = "bg-surface border-line text-ink-muted";
const NEUTRAL_DASHED = "bg-cream border-line border-dashed text-ink-muted";
const WORKING = "bg-surface border-primary text-ink";
const WAITING = "bg-peach border-apricot text-ink";
const RETRYING = "bg-cream border-secondary border-dashed text-ink";
const COMPENSATING = "bg-peach border-accent text-ink";
const SUCCESS = "bg-success-soft border-success/40 text-ink";
const DANGER = "bg-danger-soft border-danger/45 text-ink";

export const NODE_STATES: Record<NodeStateCode, Tone> = {
  NOT_STARTED: tone("Non démarré", NEUTRAL, "var(--ink-muted)"),
  CALLING: tone("Appel en cours", WORKING, "var(--primary)"),
  WAITING_RETRY: tone("Nouvelle tentative prévue", RETRYING, "var(--secondary)"),
  AWAITING_CALLBACK: tone("En attente de réponse", WAITING, "var(--secondary)"),
  SUCCEEDED: tone("Succès", SUCCESS, "var(--success)"),
  SKIPPED: tone("Ignoré", NEUTRAL_DASHED, "var(--line)"),
  FAILED: tone("Échec", DANGER, "var(--danger)"),
  ABANDONED: tone("Abandonné", NEUTRAL_DASHED, "var(--ink-muted)"),
  COMPENSATING: tone("Compensation en cours", COMPENSATING, "var(--accent)"),
  WAITING_COMPENSATION_RETRY: tone("Compensation : nouvelle tentative", `${COMPENSATING} border-dashed`, "var(--accent)"),
  COMPENSATED: tone("Compensé", "bg-cream border-apricot text-ink", "var(--accent)"),
  COMPENSATION_FAILED: tone("Compensation en échec", `${DANGER} border-danger`, "var(--danger)"),
};

export const INSTANCE_STATUSES: Record<InstanceStatus, Tone> = {
  RUNNING: tone("En cours", WAITING, "var(--primary)"),
  STOPPING: tone("Arrêt en cours", WAITING, "var(--secondary)"),
  COMPENSATING: tone("Compensation en cours", COMPENSATING, "var(--accent)"),
  COMPLETED: tone("Terminée", SUCCESS, "var(--success)"),
  STOPPED: tone("Arrêtée", NEUTRAL, "var(--ink-muted)"),
  FAILED: tone("Échouée (compensée)", DANGER, "var(--danger)"),
  IN_ANOMALY: tone("En anomalie", `${DANGER} border-danger`, "var(--danger)"),
};

export const isFinal = (status: InstanceStatus): boolean =>
  status === "COMPLETED" || status === "STOPPED" || status === "FAILED" || status === "IN_ANOMALY";

/** Label of a node run, distinguishing a tacit success (no answer before the deadline). */
export const nodeLabel = (run: NodeRun): string =>
  run.state === "SUCCEEDED" && run.tacit ? "Succès tacite" : NODE_STATES[run.state].label;

/** A node is "active" while the engine still works on it: its incoming edges are animated. */
export const isActive = (state: NodeStateCode): boolean =>
  ["CALLING", "WAITING_RETRY", "AWAITING_CALLBACK", "COMPENSATING", "WAITING_COMPENSATION_RETRY"].includes(state);

/** States whose `at` field is a moment in the future worth a countdown. */
export const hasDeadline = (state: NodeStateCode): boolean =>
  state === "AWAITING_CALLBACK" || state === "WAITING_RETRY" || state === "WAITING_COMPENSATION_RETRY";

export const JOURNAL_LABELS: Record<string, string> = {
  INSTANCE_STARTED: "Instance démarrée",
  NODE_STARTED: "Nœud démarré",
  NODE_SKIPPED: "Nœud ignoré",
  CALL_ACCEPTED: "Appel acquitté, réponse attendue",
  RESPONSE_RECEIVED: "Réponse reçue",
  RESPONSE_IGNORED: "Réponse ignorée",
  CALLBACK_RECEIVED: "Rappel reçu",
  CALLBACK_IGNORED: "Rappel ignoré (tardif ou en double)",
  TIMED_OUT: "Délai expiré",
  RETRY_SCHEDULED: "Nouvelle tentative prévue",
  NODE_SUCCEEDED: "Nœud réussi",
  NODE_FAILED: "Nœud en échec",
  NODE_ABANDONED: "Nœud abandonné",
  ORDER_STATUS_CHANGED: "Commande mise à jour",
  WORKFLOW_STOPPING: "Arrêt du workflow",
  COMPENSATION_STARTED: "Début des compensations",
  NODE_COMPENSATING: "Compensation lancée",
  NODE_COMPENSATED: "Nœud compensé",
  NODE_COMPENSATION_FAILED: "Compensation en échec",
  INSTANCE_COMPLETED: "Instance terminée",
  INSTANCE_STOPPED: "Instance arrêtée",
  INSTANCE_FAILED: "Instance échouée",
  INSTANCE_IN_ANOMALY: "Instance en anomalie",
};

/** Journal kinds worth highlighting in the timeline. */
export const JOURNAL_TONES: Record<string, "success" | "danger" | "warning" | "neutral"> = {
  NODE_SUCCEEDED: "success",
  INSTANCE_COMPLETED: "success",
  NODE_COMPENSATED: "success",
  NODE_FAILED: "danger",
  NODE_COMPENSATION_FAILED: "danger",
  INSTANCE_FAILED: "danger",
  INSTANCE_IN_ANOMALY: "danger",
  TIMED_OUT: "warning",
  RETRY_SCHEDULED: "warning",
  CALLBACK_IGNORED: "warning",
  COMPENSATION_STARTED: "warning",
};
