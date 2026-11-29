import type { CanonicalNode } from "../api/types";
import type { DraftWorkflow } from "./draft";

export interface Issue {
  /** Node concerned, or undefined for the workflow itself. */
  node?: string;
  message: string;
}

const IDENTIFIER = /^[a-z][a-z0-9-]*$/;
const SOURCE = /^(order\.status|order\.[^.\s]+|nodes\.[a-z][a-z0-9-]*\.[^\s]+)$/;

/**
 * Immediate checks while editing. The engine stays the reference: the editor also sends the YAML
 * to /api/workflows/validate, which applies exactly the rules used to load the catalogue.
 */
export function validateDraft(draft: DraftWorkflow, catalogue: CanonicalNode[]): Issue[] {
  const issues: Issue[] = [];
  const add = (message: string, node?: string) => issues.push({ node, message });

  if (!IDENTIFIER.test(draft.code)) add("Le code du workflow doit être en minuscules, chiffres et tirets (ex. commande-express).");
  if (!Number.isInteger(draft.version) || draft.version < 1) add("La version doit être un entier supérieur ou égal à 1.");
  if (!draft.orderStatusOnFailure.trim()) add("Le statut de commande en cas d'échec est obligatoire.");
  if (!draft.orderStatusOnAnomaly.trim()) add("Le statut de commande en cas d'anomalie est obligatoire.");
  if (draft.nodes.length === 0) add("Ajoutez au moins un nœud depuis la palette.");

  const ids = new Set<string>();
  const byCode = new Map(catalogue.map((c) => [c.code, c]));
  for (const node of draft.nodes) {
    if (!IDENTIFIER.test(node.id)) add(`Identifiant « ${node.id} » invalide (minuscules, chiffres et tirets).`, node.id);
    if (ids.has(node.id)) add(`L'identifiant « ${node.id} » est utilisé par plusieurs nœuds.`, node.id);
    ids.add(node.id);

    const canonical = byCode.get(node.canonical);
    if (!canonical) {
      add(`Nœud canonique inconnu : ${node.canonical}.`, node.id);
      continue;
    }
    for (const parameter of canonical.parameters) {
      const source = node.inputs[parameter]?.trim() ?? "";
      if (!source) add(`Le paramètre « ${parameter} » n'a pas de valeur.`, node.id);
      else if (!SOURCE.test(source)) add(`« ${source} » n'est pas une source valide (order.<attribut>, order.status ou nodes.<nœud>.<sortie>).`, node.id);
    }

    if (node.outcomes.length === 0) add("Définissez au moins un résultat (que faire quand le partenaire répond).", node.id);
    const triggers = new Set<string>();
    for (const outcome of node.outcomes) {
      const trigger = outcome.trigger === "timeout" ? "délai expiré" : outcome.status.trim();
      if (outcome.trigger === "status" && !trigger) add("Un résultat n'a pas de statut partenaire.", node.id);
      if (outcome.trigger === "timeout" && canonical.mode === "SYNCHRONOUS") add("Un nœud synchrone ne peut pas avoir de résultat « délai expiré ».", node.id);
      if (trigger && triggers.has(trigger)) add(`Le résultat « ${trigger} » est défini deux fois.`, node.id);
      triggers.add(trigger);
    }

    const { value, equals } = node.condition;
    if (value.trim() && !SOURCE.test(value.trim())) add(`Condition : « ${value} » n'est pas une source valide.`, node.id);
    if (value.trim() && !equals.trim()) add("Condition : précisez la valeur attendue.", node.id);
    if (!value.trim() && equals.trim()) add("Condition : précisez la donnée à comparer.", node.id);
  }

  for (const node of draft.nodes) {
    for (const predecessor of node.after) {
      if (!ids.has(predecessor)) add(`Dépend d'un nœud inconnu : ${predecessor}.`, node.id);
    }
  }

  const cycle = findCycle(draft);
  if (cycle) add(`Le graphe contient un cycle : ${cycle.join(" → ")}.`, cycle[0]);

  if (!cycle) {
    for (const node of draft.nodes) {
      const ancestors = ancestorsOf(draft, node.id);
      for (const source of [...Object.values(node.inputs), node.condition.value]) {
        const referenced = /^nodes\.([a-z][a-z0-9-]*)\./.exec(source.trim())?.[1];
        if (referenced && !ids.has(referenced)) {
          add(`« ${source} » lit la sortie d'un nœud inconnu : ${referenced}.`, node.id);
        } else if (referenced && !ancestors.has(referenced)) {
          add(`« ${source} » lit la sortie de ${referenced}, qui n'est pas exécuté avant ce nœud.`, node.id);
        }
      }
    }
  }
  return issues;
}

function ancestorsOf(draft: DraftWorkflow, id: string, seen = new Set<string>()): Set<string> {
  for (const predecessor of draft.nodes.find((n) => n.id === id)?.after ?? []) {
    if (!seen.has(predecessor)) {
      seen.add(predecessor);
      ancestorsOf(draft, predecessor, seen);
    }
  }
  return seen;
}

/** A cycle as a list of node ids, or null. */
export function findCycle(draft: DraftWorkflow): string[] | null {
  const byId = new Map(draft.nodes.map((n) => [n.id, n]));
  const state = new Map<string, "visiting" | "done">();
  const path: string[] = [];

  const visit = (id: string): string[] | null => {
    if (state.get(id) === "done") return null;
    if (state.get(id) === "visiting") return [...path.slice(path.indexOf(id)), id];
    state.set(id, "visiting");
    path.push(id);
    for (const predecessor of byId.get(id)?.after ?? []) {
      if (!byId.has(predecessor)) continue;
      const cycle = visit(predecessor);
      if (cycle) return cycle;
    }
    path.pop();
    state.set(id, "done");
    return null;
  };

  for (const node of draft.nodes) {
    const cycle = visit(node.id);
    if (cycle) return cycle.reverse();
  }
  return null;
}
