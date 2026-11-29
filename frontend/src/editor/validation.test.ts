import { catalogue, standardWorkflow } from "../test/fixtures";
import { fromDefinition, type DraftWorkflow } from "./draft";
import { findCycle, validateDraft } from "./validation";

const valid = (): DraftWorkflow => fromDefinition(standardWorkflow);

const withNode = (draft: DraftWorkflow, id: string, change: (n: DraftWorkflow["nodes"][number]) => Partial<DraftWorkflow["nodes"][number]>) => ({
  ...draft,
  nodes: draft.nodes.map((n) => (n.id === id ? { ...n, ...change(n) } : n)),
});

const messages = (draft: DraftWorkflow) => validateDraft(draft, catalogue).map((i) => i.message);

describe("validateDraft", () => {
  it("accepts the student → uber workflow", () => {
    expect(validateDraft(valid(), catalogue)).toEqual([]);
  });

  it("requires a well-formed code and at least one node", () => {
    expect(messages({ ...valid(), code: "Mon Workflow", nodes: [] })).toEqual([
      "Le code du workflow doit être en minuscules, chiffres et tirets (ex. commande-express).",
      "Ajoutez au moins un nœud depuis la palette.",
    ]);
  });

  it("detects duplicated ids and unmapped parameters", () => {
    const draft = withNode(valid(), "reservation-materiel", (n) => ({ id: "etude-financiere", inputs: { ...n.inputs, quantite: "" } }));

    expect(messages(draft)).toContain("L'identifiant « etude-financiere » est utilisé par plusieurs nœuds.");
    expect(messages(draft)).toContain("Le paramètre « quantite » n'a pas de valeur.");
  });

  it("rejects a timeout outcome on a synchronous node and a missing partner status", () => {
    const draft = withNode(valid(), "reservation-materiel", () => ({
      outcomes: [
        { trigger: "timeout", status: "", decision: "CONTINUE", orderStatus: "" },
        { trigger: "status", status: "", decision: "FAIL", orderStatus: "" },
      ],
    }));

    expect(messages(draft)).toEqual([
      "Un nœud synchrone ne peut pas avoir de résultat « délai expiré ».",
      "Un résultat n'a pas de statut partenaire.",
    ]);
  });

  it("rejects an input reading the output of a node that does not run before", () => {
    const draft = withNode(valid(), "etude-financiere", (n) => ({ inputs: { ...n.inputs, prix: "nodes.reservation-materiel.prix" } }));

    expect(messages(draft)).toEqual(["« nodes.reservation-materiel.prix » lit la sortie de reservation-materiel, qui n'est pas exécuté avant ce nœud."]);
  });

  it("names an unknown node read by an input", () => {
    const draft = withNode(valid(), "reservation-materiel", (n) => ({ inputs: { ...n.inputs, quantite: "nodes.inconnu.x" } }));

    expect(messages(draft)).toEqual(["« nodes.inconnu.x » lit la sortie d'un nœud inconnu : inconnu."]);
  });

  it("detects a cycle", () => {
    const draft = withNode(valid(), "etude-financiere", () => ({ after: ["reservation-materiel"] }));

    expect(findCycle(draft)).toEqual(["etude-financiere", "reservation-materiel", "etude-financiere"]);
    expect(messages(draft)[0]).toMatch(/^Le graphe contient un cycle/);
  });

  it("requires both parts of a condition", () => {
    const draft = withNode(valid(), "reservation-materiel", () => ({ condition: { value: "order.status", equals: "" } }));

    expect(messages(draft)).toEqual(["Condition : précisez la valeur attendue."]);
  });
});
