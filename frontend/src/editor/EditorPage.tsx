import { ReactFlowProvider, useReactFlow } from "@xyflow/react";
import { FilePlus2, FolderOpen, LayoutGrid, Redo2, Undo2 } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { useCatalogue, useWorkflows } from "../api/queries";
import type { CanonicalNode } from "../api/types";
import { Button, Card, inputClass } from "../components/ui/primitives";
import { layoutGraph } from "../domain/layout";
import { emptyDraft, fromDefinition, newNode, toJson, toYaml } from "./draft";
import { EditorCanvas } from "./EditorCanvas";
import { Inspector } from "./Inspector";
import { Palette } from "./Palette";
import { CodePreview, ValidationPanel } from "./PreviewPanel";
import { useDraftHistory } from "./useDraftHistory";
import { validateDraft } from "./validation";

export function EditorPage() {
  return (
    <ReactFlowProvider>
      <Editor />
    </ReactFlowProvider>
  );
}

function Editor() {
  const catalogue = useCatalogue();
  const workflows = useWorkflows();
  const { draft, update, undo, redo, canUndo, canRedo } = useDraftHistory();
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const { fitView } = useReactFlow();

  const canonicals = catalogue.data ?? [];
  const issues = useMemo(() => validateDraft(draft, canonicals), [draft, canonicals]);
  const yaml = useMemo(() => toYaml(draft), [draft]);
  const json = useMemo(() => toJson(draft), [draft]);
  const selected = draft.nodes.find((n) => n.id === selectedId);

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

  function open(code: string) {
    const definition = workflows.data?.find((w) => w.code === code);
    if (!definition) return;
    update(() => fromDefinition(definition));
    setSelectedId(null);
    refit();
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
            className={`${inputClass} w-auto py-1 text-xs`}
            value=""
            onChange={(e) => open(e.target.value)}
            aria-label="Ouvrir un workflow existant"
          >
            <option value="" disabled>
              Partir d'un workflow existant…
            </option>
            {workflows.data?.map((w) => (
              <option key={w.code} value={w.code}>
                {w.code} (v{w.version})
              </option>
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
        <span className="text-xs text-ink-muted">· {draft.nodes.length} nœud{draft.nodes.length > 1 ? "s" : ""}</span>
      </Card>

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
