import { Plus, Trash2, X } from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";
import type { CanonicalNode, Decision } from "../api/types";
import { formatDuration } from "../domain/time";
import { Button, Field, inputClass } from "../components/ui/primitives";
import { removeNode, renameNode, type DraftNode, type DraftOutcome, type DraftWorkflow } from "./draft";
import type { Issue } from "./validation";

const DECISIONS: Record<Decision, string> = {
  CONTINUE: "Continuer (succès)",
  STOP: "Arrêter le workflow (succès, sans compensation)",
  FAIL: "Échouer (compensation)",
};

type Update = (change: (d: DraftWorkflow) => DraftWorkflow, record?: boolean) => void;

export function Inspector({
  draft,
  selected,
  canonical,
  issues,
  update,
  onSelect,
}: {
  draft: DraftWorkflow;
  selected: DraftNode | undefined;
  canonical: CanonicalNode | undefined;
  issues: Issue[];
  update: Update;
  onSelect: (id: string | null) => void;
}) {
  return (
    <div className="flex h-full flex-col">
      <div className="border-b border-line px-4 py-2.5">
        <h3 className="text-sm font-semibold">{selected ? `Nœud ${selected.id}` : "Workflow"}</h3>
        <p className="text-xs text-ink-muted">{selected ? canonical?.code ?? selected.canonical : "Propriétés générales"}</p>
      </div>
      <div className="min-h-0 flex-1 space-y-4 overflow-y-auto p-4">
        {selected ? (
          <NodeForm key={selected.id} draft={draft} node={selected} canonical={canonical} update={update} onSelect={onSelect} />
        ) : (
          <WorkflowForm draft={draft} update={update} />
        )}
        {selected && issues.filter((i) => i.node === selected.id).length > 0 && (
          <ul className="space-y-1 rounded-lg border border-red-200 bg-red-50 p-2.5 text-xs text-red-800 dark:border-red-900 dark:bg-red-950/40 dark:text-red-200">
            {issues
              .filter((i) => i.node === selected.id)
              .map((issue, index) => (
                <li key={index}>• {issue.message}</li>
              ))}
          </ul>
        )}
      </div>
    </div>
  );
}

function WorkflowForm({ draft, update }: { draft: DraftWorkflow; update: Update }) {
  const set = (patch: Partial<DraftWorkflow>) => update((d) => ({ ...d, ...patch }));
  return (
    <>
      <div className="grid grid-cols-[1fr_90px] gap-2">
        <Field label="Code">
          <input className={`${inputClass} font-mono`} value={draft.code} onChange={(e) => set({ code: e.target.value })} />
        </Field>
        <Field label="Version">
          <input className={inputClass} type="number" min={1} value={draft.version} onChange={(e) => set({ version: Number(e.target.value) })} />
        </Field>
      </div>
      <Field label="Statut de la commande si le workflow échoue">
        <input className={`${inputClass} font-mono`} value={draft.orderStatusOnFailure} onChange={(e) => set({ orderStatusOnFailure: e.target.value })} />
      </Field>
      <Field label="Statut de la commande si une compensation échoue">
        <input className={`${inputClass} font-mono`} value={draft.orderStatusOnAnomaly} onChange={(e) => set({ orderStatusOnAnomaly: e.target.value })} />
      </Field>
      <div className="rounded-lg bg-surface-muted p-3 text-xs text-ink-muted">
        <p className="mb-1 font-medium text-ink">Comment construire le workflow</p>
        <ol className="list-decimal space-y-0.5 pl-4">
          <li>Glissez des nœuds depuis la palette.</li>
          <li>Reliez la sortie d'un nœud (●, à droite) à l'entrée d'un autre : il s'exécutera après. Deux nœuds sans lien s'exécutent en parallèle.</li>
          <li>Cliquez sur un nœud pour régler ses entrées et ses résultats.</li>
          <li>
            <kbd className="rounded border border-line px-1">Suppr</kbd> retire le nœud ou le lien sélectionné ;{" "}
            <kbd className="rounded border border-line px-1">Ctrl+Z</kbd> annule.
          </li>
        </ol>
      </div>
    </>
  );
}

function Section({ title, children, action }: { title: string; children: ReactNode; action?: ReactNode }) {
  return (
    <section className="space-y-2">
      <div className="flex items-center justify-between">
        <h4 className="text-[11px] font-semibold tracking-wide text-ink-muted uppercase">{title}</h4>
        {action}
      </div>
      {children}
    </section>
  );
}

function NodeForm({
  draft,
  node,
  canonical,
  update,
  onSelect,
}: {
  draft: DraftWorkflow;
  node: DraftNode;
  canonical: CanonicalNode | undefined;
  update: Update;
  onSelect: (id: string | null) => void;
}) {
  const [id, setId] = useState(node.id);
  useEffect(() => setId(node.id), [node.id]);
  const patch = (change: Partial<DraftNode>) =>
    update((d) => ({ ...d, nodes: d.nodes.map((n) => (n.id === node.id ? { ...n, ...change } : n)) }));
  const setOutcome = (index: number, change: Partial<DraftOutcome>) =>
    patch({ outcomes: node.outcomes.map((o, i) => (i === index ? { ...o, ...change } : o)) });

  const commitRename = () => {
    const next = id.trim();
    if (next && next !== node.id && !draft.nodes.some((n) => n.id === next)) {
      update((d) => renameNode(d, node.id, next));
      onSelect(next);
    } else {
      setId(node.id);
    }
  };

  const ancestors = draft.nodes.filter((n) => n.id !== node.id).map((n) => n.id);
  const suggestions = [
    "order.status",
    ...(canonical?.parameters ?? []).map((p) => `order.${p}`),
    ...ancestors.map((a) => `nodes.${a}.`),
  ];
  const asynchronous = canonical?.mode === "ASYNCHRONOUS";

  return (
    <>
      <datalist id={`sources-${node.id}`}>
        {suggestions.map((s) => (
          <option key={s} value={s} />
        ))}
      </datalist>

      <Field label="Identifiant du nœud">
        <input
          className={`${inputClass} font-mono`}
          value={id}
          onChange={(e) => setId(e.target.value)}
          onBlur={commitRename}
          onKeyDown={(e) => e.key === "Enter" && commitRename()}
        />
      </Field>

      {canonical && (
        <div className="grid grid-cols-2 gap-2 text-xs">
          <Info label="Partenaire" value={`${canonical.partner} / ${canonical.operation}`} />
          <Info label="Mode" value={asynchronous ? `asynchrone · ${formatDuration(canonical.callbackTimeout)}` : "synchrone"} />
          <Info label="Tentatives max." value={String(canonical.maxAttempts)} />
          <Info label="Compensation" value={canonical.compensation ?? "aucune"} />
        </div>
      )}

      <Section title="Exécuté après">
        {node.after.length === 0 ? (
          <p className="text-xs text-ink-muted">Aucun prédécesseur : démarre dès le lancement du workflow.</p>
        ) : (
          <div className="flex flex-wrap gap-1.5">
            {node.after.map((a) => (
              <span key={a} className="flex items-center gap-1 rounded-full border border-line px-2 py-0.5 font-mono text-xs">
                {a}
                <button
                  className="cursor-pointer text-ink-muted hover:text-red-600"
                  onClick={() => patch({ after: node.after.filter((x) => x !== a) })}
                  aria-label={`Retirer le lien depuis ${a}`}
                >
                  <X className="size-3" />
                </button>
              </span>
            ))}
          </div>
        )}
      </Section>

      <Section title="Entrées envoyées au partenaire">
        {(canonical?.parameters ?? Object.keys(node.inputs)).map((parameter) => (
          <Field key={parameter} label={parameter}>
            <input
              className={`${inputClass} font-mono text-xs`}
              list={`sources-${node.id}`}
              value={node.inputs[parameter] ?? ""}
              onChange={(e) => patch({ inputs: { ...node.inputs, [parameter]: e.target.value } })}
              placeholder="order.<attribut> ou nodes.<nœud>.<sortie>"
            />
          </Field>
        ))}
      </Section>

      <Section
        title="Résultats"
        action={
          <Button size="sm" variant="ghost" onClick={() => patch({ outcomes: [...node.outcomes, { trigger: "status", status: "", decision: "CONTINUE", orderStatus: "" }] })}>
            <Plus className="size-3.5" /> Ajouter
          </Button>
        }
      >
        <p className="text-xs text-ink-muted">Ce que signifie chaque réponse du partenaire. Un statut non prévu est un échec.</p>
        {node.outcomes.map((outcome, index) => (
          <div key={index} className="space-y-1.5 rounded-lg border border-line p-2.5">
            <div className="grid grid-cols-[112px_minmax(0,1fr)_auto] gap-1.5">
              <select
                className={inputClass}
                value={outcome.trigger}
                onChange={(e) => setOutcome(index, { trigger: e.target.value as DraftOutcome["trigger"] })}
                aria-label="Déclencheur"
              >
                <option value="status">Statut reçu</option>
                {asynchronous && <option value="timeout">Délai expiré</option>}
              </select>
              {outcome.trigger === "status" ? (
                <input
                  className={`${inputClass} font-mono text-xs`}
                  value={outcome.status}
                  onChange={(e) => setOutcome(index, { status: e.target.value })}
                  placeholder="statut du partenaire"
                  aria-label="Statut du partenaire"
                />
              ) : (
                <span className="self-center text-xs text-ink-muted">aucune réponse avant l'échéance</span>
              )}
              <Button size="sm" variant="ghost" onClick={() => patch({ outcomes: node.outcomes.filter((_, i) => i !== index) })} aria-label="Supprimer le résultat">
                <Trash2 className="size-3.5" />
              </Button>
            </div>
            <select className={inputClass} value={outcome.decision} onChange={(e) => setOutcome(index, { decision: e.target.value as Decision })} aria-label="Décision">
              {(Object.keys(DECISIONS) as Decision[]).map((d) => (
                <option key={d} value={d}>
                  {DECISIONS[d]}
                </option>
              ))}
            </select>
            <input
              className={`${inputClass} font-mono text-xs`}
              value={outcome.orderStatus}
              onChange={(e) => setOutcome(index, { orderStatus: e.target.value })}
              placeholder="nouveau statut de la commande (facultatif)"
              aria-label="Nouveau statut de la commande"
            />
          </div>
        ))}
      </Section>

      <Section title="Condition d'exécution (facultative)">
        <div className="grid grid-cols-[1fr_auto_1fr] items-center gap-1.5">
          <input
            className={`${inputClass} font-mono text-xs`}
            list={`sources-${node.id}`}
            value={node.condition.value}
            onChange={(e) => patch({ condition: { ...node.condition, value: e.target.value } })}
            placeholder="order.status"
            aria-label="Donnée comparée"
          />
          <span className="text-xs text-ink-muted">=</span>
          <input
            className={`${inputClass} font-mono text-xs`}
            value={node.condition.equals}
            onChange={(e) => patch({ condition: { ...node.condition, equals: e.target.value } })}
            placeholder="valeur attendue"
            aria-label="Valeur attendue"
          />
        </div>
        <p className="text-xs text-ink-muted">Si elle est fausse, le nœud et ses successeurs sont ignorés.</p>
      </Section>

      <Field label="Statut de la commande au démarrage du nœud (facultatif)">
        <input className={`${inputClass} font-mono text-xs`} value={node.orderStatusOnStart} onChange={(e) => patch({ orderStatusOnStart: e.target.value })} />
      </Field>

      <Button
        variant="danger"
        className="w-full"
        onClick={() => {
          update((d) => removeNode(d, node.id));
          onSelect(null);
        }}
      >
        <Trash2 className="size-4" /> Supprimer le nœud
      </Button>
    </>
  );
}

function Info({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-md bg-surface-muted px-2 py-1.5">
      <p className="text-[10px] text-ink-muted">{label}</p>
      <p className="truncate font-medium">{value}</p>
    </div>
  );
}
