import { fireEvent, render, screen } from "@testing-library/react";
import { standardWorkflow } from "../test/fixtures";
import { fromDefinition, toJson, toYaml } from "./draft";
import { CodePreview } from "./PreviewPanel";

describe("CodePreview", () => {
  const draft = fromDefinition(standardWorkflow);

  it("shows the YAML, then the JSON of the same workflow", () => {
    render(<CodePreview yaml={toYaml(draft)} json={toJson(draft)} fileName="commande-standard-v2" />);

    expect(screen.getByTestId("preview-yaml")).toHaveTextContent("canonical: student.etude-financiere");
    expect(screen.getByRole("button", { name: /commande-standard-v2\.yaml/ })).toBeInTheDocument();

    fireEvent.click(screen.getByRole("tab", { name: "JSON" }));

    expect(screen.getByTestId("preview-json")).toHaveTextContent('"canonical": "student.etude-financiere"');
    expect(screen.getByRole("button", { name: /commande-standard-v2\.json/ })).toBeInTheDocument();
  });
});
