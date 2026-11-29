import type { InstanceStatus, NodeRun, NodeStateCode } from "../api/types";

export interface Tone {
  label: string;
  /** Classes for a node card or a badge (background, border, text). */
  className: string;
  /** Colour of the dot and of the minimap. */
  dot: string;
}

export const NODE_STATES: Record<NodeStateCode, Tone> = {
  NOT_STARTED: { label: "Non démarré", className: "bg-surface-muted border-line text-ink-muted", dot: "#9aa4b2" },
  CALLING: { label: "Appel en cours", className: "bg-blue-50 border-blue-300 text-blue-950 dark:bg-blue-950/40 dark:border-blue-700 dark:text-blue-100", dot: "#3b82f6" },
  WAITING_RETRY: { label: "Nouvelle tentative prévue", className: "bg-orange-50 border-orange-300 text-orange-950 dark:bg-orange-950/40 dark:border-orange-700 dark:text-orange-100", dot: "#f97316" },
  AWAITING_CALLBACK: { label: "En attente de réponse", className: "bg-amber-50 border-amber-300 text-amber-950 dark:bg-amber-950/40 dark:border-amber-700 dark:text-amber-100", dot: "#f59e0b" },
  SUCCEEDED: { label: "Succès", className: "bg-emerald-50 border-emerald-300 text-emerald-950 dark:bg-emerald-950/40 dark:border-emerald-700 dark:text-emerald-100", dot: "#10b981" },
  SKIPPED: { label: "Ignoré", className: "bg-surface-muted border-line border-dashed text-ink-muted", dot: "#cbd2dc" },
  FAILED: { label: "Échec", className: "bg-red-50 border-red-400 text-red-950 dark:bg-red-950/40 dark:border-red-600 dark:text-red-100", dot: "#ef4444" },
  ABANDONED: { label: "Abandonné", className: "bg-surface-muted border-line border-dashed text-ink-muted", dot: "#9aa4b2" },
  COMPENSATING: { label: "Compensation en cours", className: "bg-orange-50 border-orange-300 text-orange-950 dark:bg-orange-950/40 dark:border-orange-700 dark:text-orange-100", dot: "#fb923c" },
  WAITING_COMPENSATION_RETRY: { label: "Compensation : nouvelle tentative", className: "bg-orange-50 border-orange-300 text-orange-950 dark:bg-orange-950/40 dark:border-orange-700 dark:text-orange-100", dot: "#fb923c" },
  COMPENSATED: { label: "Compensé", className: "bg-violet-50 border-violet-300 text-violet-950 dark:bg-violet-950/40 dark:border-violet-700 dark:text-violet-100", dot: "#8b5cf6" },
  COMPENSATION_FAILED: { label: "Compensation en échec", className: "bg-rose-100 border-rose-500 text-rose-950 dark:bg-rose-950/60 dark:border-rose-500 dark:text-rose-100", dot: "#e11d48" },
};

export const INSTANCE_STATUSES: Record<InstanceStatus, Tone> = {
  RUNNING: { label: "En cours", className: NODE_STATES.CALLING.className, dot: NODE_STATES.CALLING.dot },
  STOPPING: { label: "Arrêt en cours", className: NODE_STATES.AWAITING_CALLBACK.className, dot: NODE_STATES.AWAITING_CALLBACK.dot },
  COMPENSATING: { label: "Compensation en cours", className: NODE_STATES.COMPENSATING.className, dot: NODE_STATES.COMPENSATING.dot },
  COMPLETED: { label: "Terminée", className: NODE_STATES.SUCCEEDED.className, dot: NODE_STATES.SUCCEEDED.dot },
  STOPPED: { label: "Arrêtée", className: NODE_STATES.SKIPPED.className, dot: "#9aa4b2" },
  FAILED: { label: "Échouée (compensée)", className: NODE_STATES.FAILED.className, dot: NODE_STATES.FAILED.dot },
  IN_ANOMALY: { label: "En anomalie", className: NODE_STATES.COMPENSATION_FAILED.className, dot: NODE_STATES.COMPENSATION_FAILED.dot },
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
