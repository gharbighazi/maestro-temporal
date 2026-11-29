import { Background, BackgroundVariant, Controls, MarkerType, MiniMap, ReactFlow, ReactFlowProvider, useReactFlow, type Edge } from "@xyflow/react";
import { useEffect, useMemo, useRef } from "react";
import type { InstanceDetail } from "../api/types";
import { layoutGraph } from "../domain/layout";
import { isActive, NODE_STATES } from "../domain/states";
import { StepNode, type StepNodeType } from "./StepNode";

const nodeTypes = { step: StepNode };

/** Builds the React Flow nodes and edges of an instance: layout from the definition, colours from the runs. */
export function toFlow(instance: InstanceDetail, selectedNodeId: string | null): { nodes: StepNodeType[]; edges: Edge[] } {
  const positions = layoutGraph(instance.workflow.nodes);
  const runs = new Map(instance.nodes.map((run) => [run.id, run]));
  const nodes: StepNodeType[] = instance.workflow.nodes.map((definition) => {
    const run = runs.get(definition.id);
    if (!run) throw new Error(`No run for node ${definition.id}`);
    return {
      id: definition.id,
      type: "step",
      position: positions.get(definition.id) ?? { x: 0, y: 0 },
      data: { definition, run },
      selected: definition.id === selectedNodeId,
      draggable: false,
      connectable: false,
    };
  });
  const edges: Edge[] = instance.workflow.nodes.flatMap((definition) =>
    definition.after.map((predecessor) => {
      const target = runs.get(definition.id);
      const active = target !== undefined && isActive(target.state);
      return {
        id: `${predecessor}->${definition.id}`,
        source: predecessor,
        target: definition.id,
        type: "smoothstep",
        animated: active,
        label: definition.condition ? `si ${definition.condition.replace("order.status == ", "commande = ")}` : undefined,
        labelStyle: { fontSize: 11, fill: "var(--ink-muted)" },
        labelBgStyle: { fill: "var(--surface)" },
        style: { strokeWidth: active ? 2 : 1.5, stroke: active ? "var(--accent)" : "var(--ink-muted)" },
        markerEnd: { type: MarkerType.ArrowClosed, color: active ? "var(--accent)" : "var(--ink-muted)" },
      };
    }),
  );
  return { nodes, edges };
}

const FIT_VIEW_OPTIONS = { padding: "40px", maxZoom: 1.1 } as const;

type GraphProps = {
  instance: InstanceDetail;
  selectedNodeId: string | null;
  onSelectNode: (id: string | null) => void;
};

export function WorkflowGraph(props: GraphProps) {
  return (
    <ReactFlowProvider>
      <Graph {...props} />
    </ReactFlowProvider>
  );
}

function Graph({ instance, selectedNodeId, onSelectNode }: GraphProps) {
  const { nodes, edges } = useMemo(() => toFlow(instance, selectedNodeId), [instance, selectedNodeId]);
  const container = useRef<HTMLDivElement>(null);
  const { fitView } = useReactFlow();

  // Keep the whole graph visible when the available width changes (detail panel, window resize).
  useEffect(() => {
    const element = container.current;
    if (!element) return;
    // Slightly delayed: React Flow must first have measured its new size.
    let timer: ReturnType<typeof setTimeout> | undefined;
    const observer = new ResizeObserver(() => {
      clearTimeout(timer);
      timer = setTimeout(() => void fitView({ ...FIT_VIEW_OPTIONS, duration: 200 }), 50);
    });
    observer.observe(element);
    return () => {
      observer.disconnect();
      clearTimeout(timer);
    };
  }, [fitView]);

  return (
    <div ref={container} className="h-[380px] w-full">
      <ReactFlow
        key={`${instance.id}`}
        nodes={nodes}
        edges={edges}
        nodeTypes={nodeTypes}
        onNodeClick={(_, node) => onSelectNode(node.id)}
        onPaneClick={() => onSelectNode(null)}
        fitView
        fitViewOptions={FIT_VIEW_OPTIONS}
        minZoom={0.3}
        nodesDraggable={false}
        nodesConnectable={false}
        proOptions={{ hideAttribution: true }}
      >
        <Background variant={BackgroundVariant.Dots} gap={18} size={1} color="var(--line)" />
        <Controls showInteractive={false} position="bottom-left" />
        <MiniMap
          pannable
          zoomable
          position="bottom-right"
          style={{ width: 120, height: 72 }}
          nodeColor={(node) => NODE_STATES[(node as StepNodeType).data.run.state].dot}
          nodeBorderRadius={6}
          className="!rounded-lg !border !border-line"
        />
      </ReactFlow>
    </div>
  );
}
