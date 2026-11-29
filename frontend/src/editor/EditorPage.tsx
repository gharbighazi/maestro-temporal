import { ReactFlowProvider, useReactFlow } from "@xyflow/react";
import { CheckCircle2, CircleDashed, FilePlus2, FolderOpen, LayoutGrid, Redo2, Rocket, Save, Undo2 } from "lucide-react";
import { useEffect, useMemo, useRef, useState } from "react";
import { api, ApiError } from "../api/client";
import { useCatalogue, useHistories, useVersionActions } from "../api/queries";
import type { CanonicalNode } from "../api/types";
import { Button, Card, inputClass } from "../components/ui/primitives";
import { layoutGraph } from "../domain/layout";
import { emptyDraft, fromDefinition, newNode, toJson, toYaml, type DraftWorkflow } from "./draft";
import { EditorCanvas } from "./EditorCanvas";
import { Inspector } from "./Inspector";
import { Palette } from "./Palette";
import { CodePreview, ValidationPanel } from "./PreviewPanel";
import { PublishDialog } from "./PublishDialog";
import { useDraftHistory } from "./useDraftHistory";
import { validateDraft } from "./validation";

/** Asks the editor to open a version (from the versions page). `nonce` makes each request distinct. */
export type OpenRequest = { code: string; version: number; nonce: number };

type Notice = { kind: "success" | "error"; text: string; details?: string[] };

export function EditorPage({ openRequest }: { openRequest: OpenRequest | null }) {
  return (
    <ReactFlowProvider>
      <Editor openRequest={openRequest} />
    </ReactFlowProvider>
  );
}

function Editor({ openRequest }: { openRequest: OpenRequest | null }) {
  const catalogue = useCatalogue();
  const histories = useHistories();
  const { saveDraft, publish } = useVersionActions();
  const [savedYaml, setSavedYaml] = useState<string | null>(null);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [publishing, setPublishing] = useState(false);
  const { draft, update, undo, redo, canUndo, canRedo } = useDraftHistory();
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const { fitView } = useReactFlow();

  const canonicals = catalogue.data ?? [];
  const issues = useMemo(() => validateDraft(draft, canonicals), [draft, canonicals]);
  const yaml = useMemo(() => toYaml(draft), [draft]);
  const json = useMemo(() => toJson(draft), [draft]);
  const selected = draft.nodes.find((n) => n.id === selectedId);
  const history = histories.data?.find((h) => h.code === draft.code);
  const onServer = history?.versions.find((v) => v.version === draft.version);
  const published = onServer?.status === "PUBLISHED";
  const canSave = issues.length === 0 && !published;

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const typing = event.target instanceof HTMLInputElement || event.target instanceof HTMLTextAreaElement || event.target instanceof HTMLSelectElement;
      if (typing || !(event.ctrlKey || event.metaKey) || event.key.toLowerCase() !== "z") return;
      event.preventDefault();
      if (event.shiftKey) redo();
      else undo();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [undo, redo]);

  const refit = () => setTimeout(() => void fitView({ padding: "60px", maxZoom: 1, duration: 300 }), 50);

  /** Opens a stored version. A published version opens as the next version, since it can no longer change. */
  async function openVersion(code: string, version: number) {
    setNotice(null);
    try {
      const details = await api.version(code, version);
      if (!details.workflow) {
        setNotice({ kind: "error", text: `${code} v${version} n'est plus valide et ne peut pas être ouvert.`, details: details.errors });
        return;
      }
      const opened: DraftWorkflow = fromDefinition(details.workflow);
      const isPublished = details.summary.status === "PUBLISHED";
      const next = histories.data?.find((h) => h.code === code)?.nextVersion ?? version + 1;
      const draftToEdit = isPublished ? { ...opened, version: next } : opened;
      update(() => draftToEdit);
      setSavedYaml(isPublished ? null : toYaml(draftToEdit));
      setSelectedId(null);
      refit();
      if (isPublished) setNotice({ kind: "success", text: `v${version} ouverte comme base de la v${next} : une version publiée ne se modifie pas.` });
    } catch (e) {
      setNotice({ kind: "error", text: (e as Error).message });
    }
  }

  const lastRequest = useRef<number | null>(null);
  useEffect(() => {
    if (openRequest && openRequest.nonce !== lastRequest.current) {
      lastRequest.current = openRequest.nonce;
      void openVersion(openRequest.code, openRequest.version);
    }
  }, [openRequest]);

  const failure = (e: unknown) => {
    const error = e as ApiError;
    setNotice({ kind: "error", text: error.message, details: error.errors });
  };

  async function save() {
    setNotice(null);
    try {
      await saveDraft.mutateAsync({ source: yaml, comment: "" });
      setSavedYaml(yaml);
      setNotice({ kind: "success", text: `Brouillon ${draft.code} v${draft.version} enregistré. Il n'est pas utilisé tant qu'il n'est pas déployé.` });
    } catch (e) {
      failure(e);
    }
  }

  async function deploy(comment: string) {
    setNotice(null);
    try {
      await saveDraft.mutateAsync({ source: yaml, comment });
      await publish.mutateAsync({ code: draft.code, version: draft.version, comment });
      setSavedYaml(yaml);
      setPublishing(false);
      setNotice({ kind: "success", text: `${draft.code} v${draft.version} est déployée : les nouvelles commandes l'utilisent.` });
    } catch (e) {
      setPublishing(false);
      failure(e);
    }
  }

  function continueInNextVersion() {
    const next = history?.nextVersion ?? draft.version + 1;
    update((d) => ({ ...d, version: next }));
    setSavedYaml(null);
    setNotice(null);
  }

  function addAtFreeSpot(canonical: CanonicalNode) {
    const right = Math.max(0, ...draft.nodes.map((n) => n.position.x + 300));
    const node = newNode(draft, canonical, { x: draft.nodes.length ? right : 0, y: 0 });
    update((d) => ({ ...d, nodes: [...d.nodes, node] }));
    setSelectedId(node.id);
    refit();
  }

  function autoLayout() {
    const positions = layoutGraph(draft.nodes);
    update((d) => ({ ...d, nodes: d.nodes.map((n) => ({ ...n, position: positions.get(n.id) ?? n.position })) }));
    refit();
  }

  return (
    <div className="flex flex-col gap-4">
      <Card className="flex flex-wrap items-center gap-2 px-3 py-2">
        <Button
          size="sm"
          onClick={() => {
            if (draft.nodes.length === 0 || window.confirm("Abandonner le workflow en cours ?")) {
              update(() => emptyDraft());
              setSelectedId(null);
            }
          }}
        >
          <FilePlus2 className="size-3.5" /> Nouveau
        </Button>
        <div className="flex items-center gap-1.5">
          <FolderOpen className="size-3.5 text-ink-muted" />
          <select
            className={`${inputClass} !w-auto py-1 text-xs`}
            value=""
            onChange={(e) => {
              const [code, version] = e.target.value.split("|");
              if (code && version) void openVersion(code, Number(version));
            }}
            aria-label="Ouvrir un workflow"
          >
            <option value="" disabled>
              Ouvrir un workflow…
            </option>
            {histories.data?.map((h) => (
              <optgroup key={h.code} label={h.code}>
                {[...h.versions].reverse().map((v) => (
                  <option key={v.version} value={`${h.code}|${v.version}`}>
                    v{v.version} · {v.current ? "en service" : v.status === "PUBLISHED" ? "publiée" : "brouillon"}
                  </option>
                ))}
              </optgroup>
            ))}
          </select>
        </div>
        <span className="mx-1 h-5 w-px bg-line" />
        <Button size="sm" variant="ghost" onClick={undo} disabled={!canUndo} aria-label="Annuler">
          <Undo2 className="size-3.5" />
        </Button>
        <Button size="sm" variant="ghost" onClick={redo} disabled={!canRedo} aria-label="Rétablir">
          <Redo2 className="size-3.5" />
        </Button>
        <Button size="sm" variant="ghost" onClick={autoLayout} disabled={draft.nodes.length === 0}>
          <LayoutGrid className="size-3.5" /> Réorganiser
        </Button>
        <span className="ml-auto font-mono text-sm">
          {draft.code} <span className="text-ink-muted">v{draft.version}</span>
        </span>
        <ServerState published={published} current={onServer?.current ?? false} stored={onServer !== undefined} unsaved={savedYaml !== yaml} />
        {published ? (
          <Button size="sm" variant="primary" onClick={continueInNextVersion}>
            Continuer en v{history?.nextVersion ?? draft.version + 1}
          </Button>
        ) : (
          <>
            <Button size="sm" onClick={save} disabled={!canSave || saveDraft.isPending} title={issues.length ? "Corrigez d'abord les problèmes signalés" : undefined}>
              <Save className="size-3.5" /> Enregistrer
            </Button>
            <Button size="sm" variant="primary" onClick={() => setPublishing(true)} disabled={!canSave}>
              <Rocket className="size-3.5" /> Déployer…
            </Button>
          </>
        )}
      </Card>

      {notice && (
        <div
          role="status"
          className={
            notice.kind === "success"
              ? "rounded-lg border border-emerald-300 bg-emerald-50 px-4 py-2 text-sm text-emerald-900 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-100"
              : "rounded-lg border border-red-300 bg-red-50 px-4 py-2 text-sm text-red-900 dark:border-red-800 dark:bg-red-950/40 dark:text-red-100"
          }
        >
          {notice.text}
          {notice.details?.map((d) => (
            <div key={d} className="font-mono text-xs">
              {d}
            </div>
          ))}
        </div>
      )}

      {publishing && (
        <PublishDialog
          code={draft.code}
          version={draft.version}
          current={history?.current ?? null}
          pending={saveDraft.isPending || publish.isPending}
          onCancel={() => setPublishing(false)}
          onConfirm={(comment) => void deploy(comment)}
        />
      )}

      <div className="grid h-[600px] gap-4 xl:grid-cols-[230px_minmax(0,1fr)_360px]">
        <Card className="hidden overflow-hidden xl:block">
          <Palette catalogue={canonicals} onAdd={addAtFreeSpot} />
        </Card>
        <Card className="overflow-hidden">
          <EditorCanvas draft={draft} catalogue={canonicals} issues={issues} selectedId={selectedId} onSelect={setSelectedId} update={update} />
        </Card>
        <Card className="overflow-hidden">
          <Inspector
            draft={draft}
            selected={selected}
            canonical={canonicals.find((c) => c.code === selected?.canonical)}
            issues={issues}
            update={update}
            onSelect={setSelectedId}
          />
        </Card>
      </div>

      <div className="grid h-[460px] gap-4 xl:grid-cols-[minmax(0,1fr)_400px]">
        <Card className="overflow-hidden">
          <CodePreview yaml={yaml} json={json} fileName={`${draft.code || "workflow"}-v${draft.version}`} />
        </Card>
        <Card className="overflow-hidden">
          <ValidationPanel issues={issues} yaml={yaml} onSelectNode={setSelectedId} />
        </Card>
      </div>
    </div>
  );
}

function ServerState({ published, current, stored, unsaved }: { published: boolean; current: boolean; stored: boolean; unsaved: boolean }) {
  const [icon, text, className] = published
    ? [<CheckCircle2 key="i" className="size-3.5" />, current ? "déployée, en service" : "publiée", "text-emerald-700 dark:text-emerald-300"]
    : stored && !unsaved
      ? [<CheckCircle2 key="i" className="size-3.5" />, "brouillon enregistré", "text-ink-muted"]
      : stored
        ? [<CircleDashed key="i" className="size-3.5" />, "modifications non enregistrées", "text-amber-700 dark:text-amber-300"]
        : [<CircleDashed key="i" className="size-3.5" />, "non enregistré", "text-ink-muted"];
  return (
    <span className={`flex items-center gap-1 text-xs ${className}`} data-testid="server-state">
      {icon} {text}
    </span>
  );
}
