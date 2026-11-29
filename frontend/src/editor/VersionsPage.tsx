import clsx from "clsx";
import { FileCode2, GitCompare, History, PencilLine, Rocket, Trash2 } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { ApiError } from "../api/client";
import { useHistories, useVersion, useVersionActions } from "../api/queries";
import type { VersionSummary, WorkflowHistory } from "../api/types";
import { Badge, Button, Card, CardHeader, EmptyState, inputClass } from "../components/ui/primitives";
import type { Tone } from "../domain/states";
import { formatDateTime } from "../domain/time";
import { diffLines, diffStats } from "./diff";
import { fromDefinition, toYaml } from "./draft";
import { PublishDialog } from "./PublishDialog";

const CURRENT: Tone = { label: "En service", className: "bg-emerald-50 border-emerald-300 text-emerald-900 dark:bg-emerald-950/40 dark:border-emerald-700 dark:text-emerald-100", dot: "#10b981" };
const PUBLISHED: Tone = { label: "Publiée", className: "bg-surface-muted border-line text-ink-muted", dot: "#9aa4b2" };
const DRAFT: Tone = { label: "Brouillon", className: "bg-amber-50 border-amber-300 text-amber-900 dark:bg-amber-950/40 dark:border-amber-700 dark:text-amber-100", dot: "#f59e0b" };

const toneOf = (v: VersionSummary) => (v.current ? CURRENT : v.status === "PUBLISHED" ? PUBLISHED : DRAFT);

/** Every workflow with its versions: what runs, what is in progress, what changed. */
export function VersionsPage({ onOpenInEditor }: { onOpenInEditor: (code: string, version: number) => void }) {
  const histories = useHistories();
  const [selectedCode, setSelectedCode] = useState<string | null>(null);
  const history = histories.data?.find((h) => h.code === selectedCode) ?? histories.data?.[0];

  return (
    <div className="grid gap-4 lg:grid-cols-[300px_minmax(0,1fr)]">
      <Card className="self-start">
        <CardHeader title="Workflows" subtitle="Fichiers du dépôt et versions créées avec l'éditeur" />
        <ul className="divide-y divide-line">
          {histories.data?.map((h) => {
            const drafts = h.versions.filter((v) => v.status === "DRAFT").length;
            const orders = h.versions.reduce((sum, v) => sum + v.instances, 0);
            return (
              <li key={h.code}>
                <button
                  onClick={() => setSelectedCode(h.code)}
                  className={clsx(
                    "w-full cursor-pointer px-4 py-2.5 text-left transition hover:bg-surface-muted",
                    h.code === history?.code && "bg-accent/8 shadow-[inset_3px_0_0_var(--accent)]",
                  )}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="truncate font-mono text-sm font-semibold">{h.code}</span>
                    {h.current !== null && <Badge tone={CURRENT}>v{h.current}</Badge>}
                  </div>
                  <div className="mt-0.5 text-xs text-ink-muted">
                    {h.versions.length} version{h.versions.length > 1 ? "s" : ""}
                    {drafts > 0 && ` · ${drafts} brouillon${drafts > 1 ? "s" : ""}`} · {orders} commande{orders > 1 ? "s" : ""}
                  </div>
                </button>
              </li>
            );
          })}
        </ul>
      </Card>
      {history ? (
        <HistoryView key={history.code} history={history} onOpenInEditor={onOpenInEditor} />
      ) : (
        <Card>
          <EmptyState icon={<History className="size-10" />} title="Aucun workflow" />
        </Card>
      )}
    </div>
  );
}

function HistoryView({ history, onOpenInEditor }: { history: WorkflowHistory; onOpenInEditor: (code: string, version: number) => void }) {
  const { publish, deleteDraft } = useVersionActions();
  const [publishing, setPublishing] = useState<VersionSummary | null>(null);
  const [error, setError] = useState<string | null>(null);
  const versions = [...history.versions].reverse();
  const [compare, setCompare] = useState<{ base: number; target: number } | null>(null);

  useEffect(() => {
    const [latest, previous] = versions;
    if (!compare && latest && previous) setCompare({ base: previous.version, target: latest.version });
  }, [compare, versions]);

  const run = async (action: () => Promise<unknown>) => {
    setError(null);
    try {
      await action();
    } catch (e) {
      setError((e as ApiError).message);
    }
  };

  return (
    <div className="flex min-w-0 flex-col gap-4">
      <Card>
        <CardHeader
          title={<span className="font-mono">{history.code}</span>}
          subtitle={history.current !== null ? `v${history.current} en service · prochaine version : v${history.nextVersion}` : "Aucune version en service"}
          actions={
            <Button size="sm" variant="primary" onClick={() => onOpenInEditor(history.code, history.current ?? history.versions.at(-1)?.version ?? 1)}>
              <PencilLine className="size-3.5" /> Modifier dans l'éditeur
            </Button>
          }
        />
        {error && <p className="border-b border-line bg-red-50 px-4 py-2 text-sm text-red-700 dark:bg-red-950/40 dark:text-red-300">{error}</p>}
        <ol className="divide-y divide-line">
          {versions.map((v) => {
            const canPublish = v.status === "DRAFT" && (history.current === null || v.version > history.current);
            return (
              <li key={v.version} className="flex flex-wrap items-start justify-between gap-3 px-4 py-3" data-testid={`version-${v.version}`}>
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-semibold">v{v.version}</span>
                    <Badge tone={toneOf(v)} />
                    <span className="flex items-center gap-1 text-xs text-ink-muted">
                      {v.origin === "REPOSITORY_FILE" ? <FileCode2 className="size-3.5" /> : <PencilLine className="size-3.5" />}
                      {v.origin === "REPOSITORY_FILE" ? "fichier du dépôt" : "éditeur"}
                    </span>
                  </div>
                  {v.comment && <p className="mt-1 text-sm">{v.comment}</p>}
                  <p className="mt-0.5 text-xs text-ink-muted">
                    {v.publishedAt ? `publiée le ${formatDateTime(v.publishedAt)}` : v.updatedAt ? `modifiée le ${formatDateTime(v.updatedAt)}` : "livrée avec l'application"}
                    {" · "}
                    {v.instances} commande{v.instances > 1 ? "s" : ""}
                  </p>
                </div>
                <div className="flex flex-wrap gap-1.5">
                  <Button size="sm" onClick={() => onOpenInEditor(history.code, v.version)}>
                    <PencilLine className="size-3.5" /> Ouvrir
                  </Button>
                  {v.version > 1 && (
                    <Button size="sm" onClick={() => setCompare({ base: v.version - 1, target: v.version })}>
                      <GitCompare className="size-3.5" /> Comparer
                    </Button>
                  )}
                  {canPublish && (
                    <Button size="sm" variant="primary" onClick={() => setPublishing(v)}>
                      <Rocket className="size-3.5" /> Déployer
                    </Button>
                  )}
                  {v.status === "DRAFT" && (
                    <Button
                      size="sm"
                      variant="danger"
                      onClick={() => window.confirm(`Supprimer le brouillon v${v.version} ?`) && run(() => deleteDraft.mutateAsync({ code: history.code, version: v.version }))}
                      aria-label={`Supprimer le brouillon v${v.version}`}
                    >
                      <Trash2 className="size-3.5" />
                    </Button>
                  )}
                </div>
              </li>
            );
          })}
        </ol>
      </Card>

      {compare && <ComparePanel history={history} base={compare.base} target={compare.target} onChange={setCompare} />}

      {publishing && (
        <PublishDialog
          code={history.code}
          version={publishing.version}
          current={history.current}
          initialComment={publishing.comment}
          pending={publish.isPending}
          onCancel={() => setPublishing(null)}
          onConfirm={(comment) =>
            run(async () => {
              await publish.mutateAsync({ code: history.code, version: publishing.version, comment });
              setPublishing(null);
            })
          }
        />
      )}
    </div>
  );
}

function ComparePanel({
  history,
  base,
  target,
  onChange,
}: {
  history: WorkflowHistory;
  base: number;
  target: number;
  onChange: (value: { base: number; target: number }) => void;
}) {
  const before = useVersion(history.code, base);
  const after = useVersion(history.code, target);
  const [rawText, setRawText] = useState(false);
  // By default both versions are regenerated in the same format: only real changes show up, not comments or layout.
  const textOf = (details: typeof before.data) =>
    details ? (rawText || !details.workflow ? details.source : toYaml(fromDefinition(details.workflow))) : "";
  const lines = useMemo(
    () => (before.data && after.data ? diffLines(textOf(before.data), textOf(after.data)) : []),
    [before.data, after.data, rawText],
  );
  const stats = diffStats(lines);
  const choose = (value: number, onPick: (v: number) => void) => (
    <select className={`${inputClass} !w-20 py-1 text-xs`} value={value} onChange={(e) => onPick(Number(e.target.value))}>
      {history.versions.map((v) => (
        <option key={v.version} value={v.version}>
          v{v.version}
        </option>
      ))}
    </select>
  );

  return (
    <Card className="overflow-hidden">
      <div className="flex flex-wrap items-center gap-2 border-b border-line px-4 py-2.5">
        <GitCompare className="size-4 text-ink-muted" />
        <h3 className="text-sm font-semibold">Comparer</h3>
        {choose(base, (v) => onChange({ base: v, target }))}
        <span className="text-xs text-ink-muted">→</span>
        {choose(target, (v) => onChange({ base, target: v }))}
        <label className="ml-3 flex items-center gap-1.5 text-xs text-ink-muted">
          <input type="checkbox" checked={rawText} onChange={(e) => setRawText(e.target.checked)} />
          texte source brut (commentaires inclus)
        </label>
        <span className="ml-auto text-xs">
          <span className="text-emerald-600 dark:text-emerald-400">+{stats.added}</span>{" "}
          <span className="text-red-600 dark:text-red-400">−{stats.removed}</span>
        </span>
      </div>
      <pre className="max-h-[520px] overflow-auto bg-surface-muted py-2 font-mono text-xs leading-5" data-testid="diff">
        {lines.map((line, index) => (
          <div
            key={index}
            className={clsx(
              "flex px-3",
              line.kind === "added" && "bg-emerald-100/70 dark:bg-emerald-950/50",
              line.kind === "removed" && "bg-red-100/70 dark:bg-red-950/50",
            )}
          >
            <span className="w-8 shrink-0 select-none text-right text-ink-muted/50">{line.oldNumber ?? ""}</span>
            <span className="w-8 shrink-0 select-none text-right text-ink-muted/50">{line.newNumber ?? ""}</span>
            <span className="w-5 shrink-0 select-none pl-2 text-ink-muted">{line.kind === "added" ? "+" : line.kind === "removed" ? "−" : ""}</span>
            <span className="whitespace-pre">{line.text}</span>
          </div>
        ))}
      </pre>
    </Card>
  );
}
