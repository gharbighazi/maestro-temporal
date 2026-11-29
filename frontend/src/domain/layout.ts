import dagre from "@dagrejs/dagre";
import type { NodeDefinition } from "../api/types";

export const NODE_WIDTH = 240;
export const NODE_HEIGHT = 112;

/** Left-to-right layered layout of the workflow graph. */
export function layoutGraph(nodes: NodeDefinition[]): Map<string, { x: number; y: number }> {
  const graph = new dagre.graphlib.Graph();
  graph.setGraph({ rankdir: "LR", nodesep: 36, ranksep: 160, marginx: 16, marginy: 16 });
  graph.setDefaultEdgeLabel(() => ({}));
  for (const node of nodes) graph.setNode(node.id, { width: NODE_WIDTH, height: NODE_HEIGHT });
  for (const node of nodes) for (const predecessor of node.after) graph.setEdge(predecessor, node.id);
  dagre.layout(graph);

  const positions = new Map<string, { x: number; y: number }>();
  for (const node of nodes) {
    const { x, y } = graph.node(node.id);
    // dagre gives the centre; React Flow expects the top-left corner.
    positions.set(node.id, { x: x - NODE_WIDTH / 2, y: y - NODE_HEIGHT / 2 });
  }
  return positions;
}
