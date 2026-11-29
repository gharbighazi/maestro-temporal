import clsx from "clsx";
import { AlertTriangle, CheckCircle2, CircleDot, Clock, MousePointerClick, Workflow, X } from "lucide-react";
import { useState, type ReactNode } from "react";
import { useInstance } from "../api/queries";
import type { InstanceDetail, JournalEntry, NodeDefinition, NodeRun } from "../api/types";
import { hasDeadline, INSTANCE_STATUSES, JOURNAL_LABELS, JOURNAL_TONES, NODE_STATES, nodeLabel } from "../domain/states";
import { formatDateTime, formatDuration, formatTime } from "../domain/time";
import { WorkflowGraph } from "./WorkflowGraph";
import { Badge, Button, Card, Countdown, EmptyState, KeyValues } from "./ui/primitives";

export function InstanceView({ instanceId }: { instanceId: string | null }) {
  const instance = useInstance(instanceId);
  const [selectedNode, setSelectedNode] = useState<string | null>(null);
  const [tab, setTab] = useState<"journal" | "order">("journal");

  if (!instanceId || !instance.data) {
    return (
      <Card className="flex h-full items-center justify-center">
        <EmptyState icon={<Workflow className="size-10" />} title="Aucune instance sélectionnée">
          Choisissez une instance dans la liste, ou démarrez une commande, pour suivre son workflow en temps réel.
        </EmptyState>
      </Card>
    );
  }

  const detail = instance.data;
  const node = selectedNode ? detail.workflow.nodes.find((n) => n.id === selectedNode) : undefined;
  const run = selectedNode ? detail.nodes.find((n) => n.id === selectedNode) : undefined;

  return (
    <div className="flex min-w-0 flex-col gap-4">
      <InstanceHeader detail={detail} />

      <Card className="overflow-hidden">
        <div className="flex items-center justify-between border-b border-line px-4 py-2.5">
          <h3 className="text-sm font-semibold">
            Graphe <span className="font-normal text-ink-muted">· {detail.workflow.code} v{detail.workflow.version}</span>
          </h3>
          <span className="flex items-center gap-1 text-xs text-ink-muted">
            <MousePointerClick className="size-3.5" /> Cliquez sur un nœud pour le détail
          </span>
        </div>
        <div className="flex flex-col lg:flex-row">
          <div className="min-w-0 flex-1">
            <WorkflowGraph instance={detail} selectedNodeId={selectedNode} onSelectNode={setSelectedNode} />
          </div>
          {node && run && <NodePanel definition={node} run={run} onClose={() => setSelectedNode(null)} />}
        </div>
        <Legend />
      </Card>

      <Card>
        <div className="flex gap-1 border-b border-line px-3 pt-2">
          <TabButton active={tab === "journal"} onClick={() => setTab("journal")}>
            Journal · {detail.journal.length}
          </TabButton>
          <TabButton active={tab === "order"} onClick={() => setTab("order")}>
            Données de la commande
          </TabButton>
        </div>
        <div className="p-4">
          {tab === "journal" ? (
            <Timeline entries={detail.journal} />
          ) : (
            <KeyValues entries={Object.entries(detail.order.attributes).map(([k, v]) => [k, v])} />
          )}
        </div>
      </Card>
    </div>
  );
}

function InstanceHeader({ detail }: { detail: InstanceDetail }) {
  const deadlines = detail.nodes.filter((n) => hasDeadline(n.state) && n.at);
  return (
    <Card className="p-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-xs text-ink-muted">Commande</p>
          <h2 className="text-xl font-semibold tracking-tight">{detail.order.id}</h2>
          <p className="mt-0.5 font-mono text-[11px] text-ink-muted">{detail.id}</p>
        </div>
        <Badge tone={INSTANCE_STATUSES[detail.status]} className="text-sm" />
      </div>
      <div className="mt-4 grid grid-cols-2 gap-3 sm:grid-cols-4">
        <Stat label="Statut de la commande" value={<span className="font-mono text-sm">{detail.order.status}</span>} />
        <Stat label="Démarrée" value={formatDateTime(detail.startedAt)} />
        <Stat
          label="Progression"
          value={`${detail.nodes.filter((n) => n.state === "SUCCEEDED").length} / ${detail.nodes.length} nœuds réussis`}
        />
        <Stat
          label="Prochaine échéance"
          value={
            deadlines[0]?.at ? (
              <span className="flex items-center gap-1">
                <Clock className="size-3.5" /> {deadlines[0].id} · <Countdown deadline={deadlines[0].at} />
              </span>
            ) : (
              "—"
            )
          }
        />
      </div>
    </Card>
  );
}

function Stat({ label, value }: { label: string; value: ReactNode }) {
  return (
    <div className="rounded-lg bg-surface-muted px-3 py-2">
      <p className="text-[11px] text-ink-muted">{label}</p>
      <div className="mt-0.5 truncate text-sm font-medium">{value}</div>
    </div>
  );
}

function NodePanel({ definition, run, onClose }: { definition: NodeDefinition; run: NodeRun; onClose: () => void }) {
  const json = (o: Record<string, string>) =>
    Object.keys(o).length ? (
      <pre className="overflow-x-auto rounded-md bg-surface-muted p-2 font-mono text-[11px]">{JSON.stringify(o, null, 2)}</pre>
    ) : (
      <span className="text-ink-muted">—</span>
    );
  return (
    <aside className="w-full shrink-0 border-t border-line p-4 lg:w-[340px] lg:border-t-0 lg:border-l" aria-label="Détail du nœud">
      <div className="mb-3 flex items-start justify-between gap-2">
        <div>
          <h3 className="font-semibold">{definition.id}</h3>
          <p className="text-xs text-ink-muted">
            {definition.partner} / {definition.operation} · {definition.mode === "ASYNCHRONOUS" ? "asynchrone" : "synchrone"}
          </p>
        </div>
        <Button variant="ghost" size="sm" onClick={onClose} aria-label="Fermer">
          <X className="size-4" />
        </Button>
      </div>
      <KeyValues
        entries={[
          ["État", <Badge key="s" tone={NODE_STATES[run.state]}>{nodeLabel(run)}</Badge>],
          ...(run.attempt ? ([["Tentative", `${run.attempt} / ${definition.maxAttempts}`]] as [string, ReactNode][]) : []),
          ...(hasDeadline(run.state) && run.at
            ? ([[run.state === "AWAITING_CALLBACK" ? "Échéance" : "Prochaine tentative", <span key="d">{formatTime(run.at)} · <Countdown deadline={run.at} /></span>]] as [string, ReactNode][])
            : []),
          ...(definition.callbackTimeout ? ([["Délai de réponse", formatDuration(definition.callbackTimeout)]] as [string, ReactNode][]) : []),
          ...(definition.condition ? ([["Condition", <code key="c" className="text-xs">{definition.condition}</code>]] as [string, ReactNode][]) : []),
          ["Compensation", definition.compensation ?? "aucune"],
          ...(run.reason ? ([["Raison", run.reason]] as [string, ReactNode][]) : []),
          ...(run.lastError ? ([["Dernière erreur", <span key="e" className="text-red-600 dark:text-red-400">{run.lastError}</span>]] as [string, ReactNode][]) : []),
          ["Entrées envoyées", json(run.inputs)],
          ["Sorties reçues", json(run.outputs)],
        ]}
      />
    </aside>
  );
}

function Legend() {
  const shown = ["NOT_STARTED", "CALLING", "AWAITING_CALLBACK", "WAITING_RETRY", "SUCCEEDED", "SKIPPED", "FAILED", "COMPENSATING", "COMPENSATED", "COMPENSATION_FAILED"] as const;
  return (
    <div className="flex flex-wrap gap-x-3 gap-y-1 border-t border-line px-4 py-2 text-[11px] text-ink-muted">
      {shown.map((code) => (
        <span key={code} className="flex items-center gap-1">
          <span className="size-2 rounded-full" style={{ background: NODE_STATES[code].dot }} />
          {NODE_STATES[code].label}
        </span>
      ))}
    </div>
  );
}

function TabButton({ active, onClick, children }: { active: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button
      onClick={onClick}
      className={clsx(
        "-mb-px cursor-pointer border-b-2 px-3 py-2 text-sm transition",
        active ? "border-accent font-medium text-ink" : "border-transparent text-ink-muted hover:text-ink",
      )}
    >
      {children}
    </button>
  );
}

const TIMELINE_ICONS = {
  success: <CheckCircle2 className="size-4 text-emerald-500" />,
  danger: <AlertTriangle className="size-4 text-red-500" />,
  warning: <Clock className="size-4 text-amber-500" />,
  neutral: <CircleDot className="size-4 text-ink-muted/70" />,
};

function Timeline({ entries }: { entries: JournalEntry[] }) {
  return (
    <ol className="max-h-[360px] space-y-0 overflow-y-auto">
      {[...entries].reverse().map((entry, index) => (
        <li key={`${entry.at}-${index}`} className="grid grid-cols-[16px_72px_1fr] items-start gap-x-3 border-b border-line/60 py-2 text-sm last:border-b-0">
          <span className="pt-0.5">{TIMELINE_ICONS[JOURNAL_TONES[entry.kind] ?? "neutral"]}</span>
          <span className="font-mono text-xs leading-5 text-ink-muted">{formatTime(entry.at)}</span>
          <span className="min-w-0">
            <span className="font-medium">{JOURNAL_LABELS[entry.kind] ?? entry.kind}</span>
            {entry.node && <span className="ml-1.5 rounded bg-surface-muted px-1.5 py-0.5 font-mono text-[11px]">{entry.node}</span>}
            {entry.detail && <span className="block truncate text-xs text-ink-muted">{entry.detail}</span>}
          </span>
        </li>
      ))}
    </ol>
  );
}
