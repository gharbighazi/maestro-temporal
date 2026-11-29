import { Handle, Position, type Node, type NodeProps } from "@xyflow/react";
import clsx from "clsx";
import { ArrowLeftRight, Clock, RotateCcw, Undo2, Zap } from "lucide-react";
import type { NodeDefinition, NodeRun } from "../api/types";
import { hasDeadline, isActive, NODE_STATES, nodeLabel } from "../domain/states";
import { NODE_HEIGHT, NODE_WIDTH } from "../domain/layout";
import { formatDateTime } from "../domain/time";
import { Countdown } from "./ui/primitives";

export type StepNodeData = { definition: NodeDefinition; run: NodeRun };
export type StepNodeType = Node<StepNodeData, "step">;

/** One node of the workflow graph, coloured by its execution state. */
export function StepNode({ data, selected }: NodeProps<StepNodeType>) {
  const { definition, run } = data;
  const tone = NODE_STATES[run.state];
  const asynchronous = definition.mode === "ASYNCHRONOUS";
  return (
    <div
      data-testid={`step-${definition.id}`}
      style={{ width: NODE_WIDTH, height: NODE_HEIGHT }}
      className={clsx(
        "flex flex-col justify-between rounded-xl border-2 px-3 py-2.5 shadow-sm transition",
        tone.className,
        selected && "ring-4 ring-apricot/50",
        isActive(run.state) && "shadow-md",
      )}
    >
      <Handle type="target" position={Position.Left} className="!size-2 !border-0 !bg-ink-muted" />
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <div className="truncate text-sm font-semibold">{definition.id}</div>
          <div className="flex items-center gap-1 text-[11px] opacity-75">
            {asynchronous ? <ArrowLeftRight className="size-3" /> : <Zap className="size-3" />}
            {definition.partner} · {asynchronous ? "asynchrone" : "synchrone"}
          </div>
        </div>
        {definition.compensation && <Undo2 className="size-3.5 shrink-0 opacity-50" aria-label="compensable" />}
      </div>
      <div>
        <div className="flex items-center gap-1.5 text-sm font-semibold">
          <span className={clsx("size-2 rounded-full", isActive(run.state) && "animate-pulse")} style={{ background: tone.dot }} />
          {nodeLabel(run)}
        </div>
        <div className="mt-0.5 flex items-center gap-1 text-[11px] opacity-80">
          {hasDeadline(run.state) && run.at ? (
            <>
              <Clock className="size-3" /> <Countdown deadline={run.at} />
            </>
          ) : run.state === "SUCCEEDED" && run.at ? (
            formatDateTime(run.at)
          ) : run.attempt && run.attempt > 1 ? (
            <>
              <RotateCcw className="size-3" /> tentative {run.attempt}/{definition.maxAttempts}
            </>
          ) : (
            " "
          )}
        </div>
      </div>
      <Handle type="source" position={Position.Right} className="!size-2 !border-0 !bg-ink-muted" />
    </div>
  );
}
