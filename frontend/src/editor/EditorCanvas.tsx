import {
  Background,
  BackgroundVariant,
  Controls,
  MarkerType,
  MiniMap,
  ReactFlow,
  useReactFlow,
  type Connection,
  type Edge,
  type EdgeChangeset,
  type NodeChangeset,
} from "@xyflow/react";
import { MousePointerClick } from "lucide-react";
import { useEffect, useMemo, useState, type DragEvent } from "react";
import type { CanonicalNode } from "../api/types";
import { NODE_HEIGHT, NODE_WIDTH } from "../domain/layout";
import { newNode, removeNode, type DraftWorkflow } from "./draft";
import { EditorNode, type EditorNodeType } from "./EditorNode";
import type { Issue } from "./validation";

export const CANONICAL_DRAG_TYPE = "application/x-maestro-canonical";

const nodeTypes = { editor: EditorNode };

const edgeId = (source: string, target: string) => `${source}->${target}`;

/** True if `target` is already upstream of `source`: linking source → target would create a cycle. */
function createsCycle(draft: DraftWorkflow, source: string, target: string): boolean {
  const upstream = new Set<string>();
  const stack = [source];
  while (stack.length) {
    const current = stack.pop() as string;
    if (current === target) return true;
    for (const p of draft.nodes.find((n) => n.id === current)?.after ?? []) {
      if (!upstream.has(p)) {
        upstream.add(p);
        stack.push(p);
      }
    }
  }
  return false;
}

export function EditorCanvas({
  draft,
  catalogue,
  issues,
  selectedId,
  onSelect,
  update,
}: {
  draft: DraftWorkflow;
  catalogue: CanonicalNode[];
  issues: Issue[];
  selectedId: string | null;
  onSelect: (id: string | null) => void;
  update: (change: (d: DraftWorkflow) => DraftWorkflow, record?: boolean) => void;
}) {
  const { screenToFlowPosition } = useReactFlow();
  const byCode = useMemo(() => new Map(catalogue.map((c) => [c.code, c])), [catalogue]);
  const [flowNodes, setFlowNodes] = useState<EditorNodeType[]>([]);
  const [selectedEdge, setSelectedEdge] = useState<string | null>(null);

  // React Flow keeps internal data (measured size, dragging); the draft stays the source of truth.
  useEffect(() => {
    setFlowNodes((previous) => {
      const byId = new Map(previous.map((n) => [n.id, n]));
      return draft.nodes.map((node) => ({
        ...byId.get(node.id),
        id: node.id,
        type: "editor" as const,
        position: node.position,
        selected: node.id === selectedId,
        data: { node, canonical: byCode.get(node.canonical), issues: issues.filter((i) => i.node === node.id).length },
      }));
    });
  }, [draft.nodes, selectedId, issues, byCode]);

  const edges: Edge[] = useMemo(
    () =>
      draft.nodes.flatMap((node) =>
        node.after.map((predecessor) => {
          const id = edgeId(predecessor, node.id);
          const selected = id === selectedEdge;
          return {
            id,
            source: predecessor,
            target: node.id,
            type: "smoothstep",
            selected,
            label: node.condition.value ? `si ${node.condition.equals || "…"}` : undefined,
            labelStyle: { fontSize: 11, fill: "var(--ink-muted)" },
            labelBgStyle: { fill: "var(--surface)" },
            style: { strokeWidth: selected ? 2.5 : 1.5, stroke: selected ? "var(--accent)" : "var(--ink-muted)" },
            markerEnd: { type: MarkerType.ArrowClosed, color: selected ? "var(--accent)" : "var(--ink-muted)" },
          };
        }),
      ),
    [draft.nodes, selectedEdge],
  );

  function onNodesChange(changes: NodeChangeset<EditorNodeType>) {
    setFlowNodes((nodes) => changes.applyTo(nodes));
    for (const change of changes.getByType("position")) {
      const position = change.position;
      if (position) {
        update(
          (d) => ({ ...d, nodes: d.nodes.map((n) => (n.id === change.id ? { ...n, position } : n)) }),
          change.dragging === false,
        );
      }
    }
    for (const change of changes.getByType("remove")) {
      update((d) => removeNode(d, change.id));
      if (change.id === selectedId) onSelect(null);
    }
    for (const change of changes.getByType("select")) {
      if (change.selected) {
        onSelect(change.id);
        setSelectedEdge(null);
      }
    }
  }

  function onEdgesChange(changes: EdgeChangeset<Edge>) {
    for (const change of changes.getByType("remove")) {
      const [source, target] = change.id.split("->");
      update((d) => ({ ...d, nodes: d.nodes.map((n) => (n.id === target ? { ...n, after: n.after.filter((a) => a !== source) } : n)) }));
    }
    for (const change of changes.getByType("select")) {
      if (change.selected) {
        setSelectedEdge(change.id);
        onSelect(null);
      }
    }
  }

  const isValidConnection = (connection: Connection | Edge) =>
    connection.source !== connection.target &&
    !draft.nodes.find((n) => n.id === connection.target)?.after.includes(connection.source) &&
    !createsCycle(draft, connection.source, connection.target);

  function onConnect(connection: Connection) {
    if (!isValidConnection(connection)) return;
    update((d) => ({
      ...d,
      nodes: d.nodes.map((n) => (n.id === connection.target ? { ...n, after: [...n.after, connection.source] } : n)),
    }));
  }

  function onDrop(event: DragEvent) {
    event.preventDefault();
    const canonical = byCode.get(event.dataTransfer.getData(CANONICAL_DRAG_TYPE));
    if (!canonical) return;
    const point = screenToFlowPosition({ x: event.clientX, y: event.clientY });
    const position = { x: point.x - NODE_WIDTH / 2, y: point.y - NODE_HEIGHT / 2 };
    const node = newNode(draft, canonical, position);
    update((d) => ({ ...d, nodes: [...d.nodes, node] }));
    onSelect(node.id);
  }

  return (
    <div
      className="relative h-full w-full"
      onDragOver={(event) => {
        event.preventDefault();
        event.dataTransfer.dropEffect = "copy";
      }}
      onDrop={onDrop}
      data-testid="editor-canvas"
    >
      <ReactFlow
        nodes={flowNodes}
        edges={edges}
        nodeTypes={nodeTypes}
        onNodesChange={onNodesChange}
        onEdgesChange={onEdgesChange}
        onConnect={onConnect}
        isValidConnection={isValidConnection}
        onPaneClick={() => {
          onSelect(null);
          setSelectedEdge(null);
        }}
        deleteKeyCode={["Backspace", "Delete"]}
        fitView
        fitViewOptions={{ padding: "60px", maxZoom: 1 }}
        snapToGrid
        snapGrid={[16, 16]}
        defaultEdgeOptions={{ type: "smoothstep" }}
        proOptions={{ hideAttribution: true }}
      >
        <Background variant={BackgroundVariant.Dots} gap={16} size={1} color="var(--line)" />
        <Controls position="bottom-left" showInteractive={false} />
        <MiniMap pannable zoomable position="bottom-right" style={{ width: 120, height: 72 }} className="!rounded-lg !border !border-line" />
      </ReactFlow>
      {draft.nodes.length === 0 && (
        <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center gap-2 text-center text-ink-muted">
          <MousePointerClick className="size-8 opacity-60" />
          <p className="text-sm font-medium text-ink">Glissez un nœud depuis la palette</p>
          <p className="max-w-xs text-xs">Reliez ensuite la sortie (à droite) d'un nœud à l'entrée (à gauche) d'un autre pour définir l'ordre d'exécution.</p>
        </div>
      )}
      {selectedEdge && (
        <div className="absolute top-3 left-1/2 -translate-x-1/2 rounded-lg border border-line bg-surface px-3 py-1.5 text-xs shadow">
          Lien sélectionné · <kbd className="rounded border border-line px-1">Suppr</kbd> pour le retirer
        </div>
      )}
    </div>
  );
}
