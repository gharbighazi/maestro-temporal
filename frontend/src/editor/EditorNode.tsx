import { Handle, Position, type Node, type NodeProps } from "@xyflow/react";
import clsx from "clsx";
import { AlertCircle, ArrowLeftRight, Filter, Undo2, Zap } from "lucide-react";
import type { CanonicalNode } from "../api/types";
import { NODE_HEIGHT, NODE_WIDTH } from "../domain/layout";
import type { DraftNode } from "./draft";

export type EditorNodeData = { node: DraftNode; canonical: CanonicalNode | undefined; issues: number };
export type EditorNodeType = Node<EditorNodeData, "editor">;

export function EditorNode({ data, selected }: NodeProps<EditorNodeType>) {
  const { node, canonical, issues } = data;
  const asynchronous = canonical?.mode === "ASYNCHRONOUS";
  return (
    <div
      data-testid={`editor-node-${node.id}`}
      style={{ width: NODE_WIDTH, height: NODE_HEIGHT }}
      className={clsx(
        "flex flex-col justify-between rounded-xl border-2 bg-surface px-3 py-2.5 shadow-sm transition",
        issues > 0 ? "border-red-400 dark:border-red-600" : "border-line",
        selected && "ring-4 ring-accent/30 border-accent",
      )}
    >
      <Handle type="target" position={Position.Left} className="!size-3 !border-2 !border-surface !bg-ink-muted" />
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <div className="truncate text-sm font-semibold">{node.id}</div>
          <div className="truncate font-mono text-[11px] text-ink-muted">{node.canonical}</div>
        </div>
        {issues > 0 && (
          <span className="flex shrink-0 items-center gap-0.5 rounded-full bg-red-100 px-1.5 text-[11px] font-semibold text-red-700 dark:bg-red-950 dark:text-red-300">
            <AlertCircle className="size-3" /> {issues}
          </span>
        )}
      </div>
      <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-ink-muted">
        <span className="flex items-center gap-1 rounded bg-surface-muted px-1.5 py-0.5">
          {asynchronous ? <ArrowLeftRight className="size-3" /> : <Zap className="size-3" />}
          {canonical?.partner ?? "?"} · {asynchronous ? "async" : "sync"}
        </span>
        {node.condition.value && (
          <span className="flex items-center gap-1 rounded bg-surface-muted px-1.5 py-0.5" title={`${node.condition.value} == ${node.condition.equals}`}>
            <Filter className="size-3" /> condition
          </span>
        )}
        {canonical?.compensation && (
          <span className="flex items-center gap-1 rounded bg-surface-muted px-1.5 py-0.5" title={`compensation : ${canonical.compensation}`}>
            <Undo2 className="size-3" /> compensable
          </span>
        )}
        <span className="ml-auto">{node.outcomes.length} résultat{node.outcomes.length > 1 ? "s" : ""}</span>
      </div>
      <Handle type="source" position={Position.Right} className="!size-3 !border-2 !border-surface !bg-accent" />
    </div>
  );
}
