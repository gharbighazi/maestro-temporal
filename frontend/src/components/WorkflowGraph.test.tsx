import { ReactFlowProvider } from "@xyflow/react";
import { render, screen } from "@testing-library/react";
import { studentThenUber } from "../test/fixtures";
import { StepNode } from "./StepNode";
import { toFlow } from "./WorkflowGraph";

describe("toFlow", () => {
  it("lays the graph out from left to right", () => {
    const { nodes } = toFlow(studentThenUber(), null);

    const [study, reservation] = nodes;
    expect(study?.position.x).toBeLessThan(reservation?.position.x ?? 0);
  });

  it("animates the edge leading to a node the engine is working on", () => {
    const waiting = toFlow(studentThenUber({ state: "SUCCEEDED" }, { state: "CALLING", attempt: 1 }), null);
    const done = toFlow(studentThenUber({ state: "SUCCEEDED" }, { state: "SUCCEEDED" }), null);

    expect(waiting.edges[0]?.animated).toBe(true);
    expect(done.edges[0]?.animated).toBe(false);
  });

  it("labels a conditional edge in business terms", () => {
    const { edges } = toFlow(studentThenUber(), null);

    expect(edges[0]?.label).toBe("si commande = VALIDEE_JURIDIQUEMENT");
  });

  it("marks the selected node", () => {
    const { nodes } = toFlow(studentThenUber(), "reservation-materiel");

    expect(nodes.find((n) => n.id === "reservation-materiel")?.selected).toBe(true);
  });
});

describe("StepNode", () => {
  function renderNode(instance = studentThenUber()) {
    const node = toFlow(instance, null).nodes[0];
    if (!node) throw new Error("no node");
    render(
      <ReactFlowProvider>
        <StepNode
          id={node.id}
          data={node.data}
          type="step"
          selected={false}
          dragging={false}
          zIndex={0}
          isConnectable={false}
          positionAbsoluteX={0}
          positionAbsoluteY={0}
          draggable={false}
          selectable
          deletable={false}
        />
      </ReactFlowProvider>,
    );
  }

  it("shows the partner, the call mode and a countdown while waiting for a callback", () => {
    const inOneHour = new Date(Date.now() + 3_600_000 + 5_000).toISOString();
    renderNode(studentThenUber({ state: "AWAITING_CALLBACK", attempt: 1, at: inOneHour }));

    expect(screen.getByText("student · asynchrone")).toBeInTheDocument();
    expect(screen.getByText("En attente de réponse")).toBeInTheDocument();
    expect(screen.getByText(/dans 1 h 0 min/)).toBeInTheDocument();
  });

  it("shows a tacit success", () => {
    renderNode(studentThenUber({ state: "SUCCEEDED", tacit: true, at: "2026-12-01T10:00:00Z" }));

    expect(screen.getByText("Succès tacite")).toBeInTheDocument();
  });
});
