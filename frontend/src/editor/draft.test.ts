import { parse } from "yaml";
import { catalogue, standardWorkflow, studentCanonical } from "../test/fixtures";
import { emptyDraft, fromDefinition, newNode, removeNode, renameNode, toDocument, toJson, toYaml } from "./draft";

describe("YAML and JSON generation", () => {
  const draft = { ...fromDefinition(standardWorkflow), version: 2 };

  it("produces the same YAML as the hand-written workflow file", () => {
    expect(toYaml(draft)).toBe(`# Généré par l'éditeur visuel de Maestro.

code: commande-standard
version: 2
order-status-on-failure: ANNULEE
order-status-on-anomaly: EN_ANOMALIE
nodes:
  - id: etude-financiere
    canonical: student.etude-financiere
    order-status-on-start: EN_ETUDE
    inputs:
      prix: order.prix
      dateCommande: order.date
      adresseLivraison: order.adresseLivraison
    outcomes:
      - on-status: commande_valide_juridique
        decision: CONTINUE
        order-status: VALIDEE_JURIDIQUEMENT
      - on-status: commande_refusee_juridique
        decision: STOP
        order-status: REFUSEE_JURIDIQUEMENT
      - on-timeout: true
        decision: CONTINUE
        order-status: VALIDEE_JURIDIQUEMENT
  - id: reservation-materiel
    canonical: uber.reservation-materiel
    after: [ etude-financiere ]
    condition: { value: order.status, equals: VALIDEE_JURIDIQUEMENT }
    inputs:
      quantite: order.quantiteMateriel
      adresseLivraison: order.adresseLivraison
    outcomes:
      - on-status: materiel_reserve
        decision: CONTINUE
        order-status: MATERIEL_RESERVE
`);
  });

  it("produces JSON and YAML describing the same document", () => {
    expect(JSON.parse(toJson(draft))).toEqual(parse(toYaml(draft)));
    expect(JSON.parse(toJson(draft))).toEqual(toDocument(draft));
  });

  it("opens a workflow with its own code and version", () => {
    expect(fromDefinition(standardWorkflow)).toMatchObject({ code: "commande-standard", version: 1 });
  });
});

describe("editing", () => {
  it("creates a node reading its parameters from the order, with a unique id", () => {
    const draft = emptyDraft();
    const first = newNode(draft, studentCanonical, { x: 0, y: 0 });
    const second = newNode({ ...draft, nodes: [first] }, studentCanonical, { x: 0, y: 0 });

    expect(first.id).toBe("etude-financiere");
    expect(second.id).toBe("etude-financiere-2");
    expect(first.inputs).toEqual({ adresseLivraison: "order.adresseLivraison", dateCommande: "order.dateCommande", prix: "order.prix" });
  });

  it("renames a node everywhere it is referenced", () => {
    const draft = fromDefinition(standardWorkflow);
    const withOutputInput = {
      ...draft,
      nodes: draft.nodes.map((n) => (n.id === "reservation-materiel" ? { ...n, inputs: { ...n.inputs, quantite: "nodes.etude-financiere.quantite" } } : n)),
    };

    const renamed = renameNode(withOutputInput, "etude-financiere", "etude");

    const reservation = renamed.nodes.find((n) => n.id === "reservation-materiel");
    expect(renamed.nodes.map((n) => n.id)).toEqual(["etude", "reservation-materiel"]);
    expect(reservation?.after).toEqual(["etude"]);
    expect(reservation?.inputs.quantite).toBe("nodes.etude.quantite");
  });

  it("removes a node and the edges leading from it", () => {
    const draft = removeNode(fromDefinition(standardWorkflow), "etude-financiere");

    expect(draft.nodes.map((n) => n.id)).toEqual(["reservation-materiel"]);
    expect(draft.nodes[0]?.after).toEqual([]);
  });

  it("knows the catalogue fixture", () => {
    expect(catalogue).toHaveLength(2);
  });
});
