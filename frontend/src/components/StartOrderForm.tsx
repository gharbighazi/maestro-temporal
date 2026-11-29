import { Play } from "lucide-react";
import { useState, type FormEvent } from "react";
import { useStartWorkflow, useWorkflows } from "../api/queries";
import { Button, Card, CardHeader, Field, inputClass } from "./ui/primitives";

const randomOrderId = () => `cmd-${Math.floor(Math.random() * 9000 + 1000)}`;

const DEFAULT_ATTRIBUTES = {
  prix: "1200.00",
  date: new Date().toISOString().slice(0, 10),
  adresseLivraison: "12 rue des Lilas, Lyon",
  quantiteMateriel: "4",
};

export function StartOrderForm({ onStarted }: { onStarted: (instanceId: string) => void }) {
  const workflows = useWorkflows();
  const start = useStartWorkflow();
  const [workflow, setWorkflow] = useState<string>("");
  const [orderId, setOrderId] = useState(randomOrderId);
  const [attributes, setAttributes] = useState(() => JSON.stringify(DEFAULT_ATTRIBUTES, null, 2));
  const [error, setError] = useState<string | null>(null);

  const selected = workflow || workflows.data?.[0]?.code || "";

  async function submit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    let parsed: Record<string, string>;
    try {
      parsed = JSON.parse(attributes) as Record<string, string>;
    } catch {
      setError("Les données de la commande ne sont pas un JSON valide.");
      return;
    }
    try {
      const { instanceId } = await start.mutateAsync({ code: selected, orderId, attributes: parsed });
      setOrderId(randomOrderId());
      onStarted(instanceId);
    } catch (e) {
      setError((e as Error).message);
    }
  }

  return (
    <Card>
      <CardHeader title="Nouvelle commande" subtitle="Démarre la dernière version du workflow choisi" />
      <form onSubmit={submit} className="space-y-3 p-4">
        <Field label="Workflow">
          <select className={inputClass} value={selected} onChange={(e) => setWorkflow(e.target.value)}>
            {workflows.data?.map((w) => (
              <option key={w.code} value={w.code}>
                {w.code} (v{w.version}) · {w.nodes.length} nœuds
              </option>
            ))}
          </select>
        </Field>
        <Field label="Identifiant de commande">
          <input className={inputClass} value={orderId} onChange={(e) => setOrderId(e.target.value)} required />
        </Field>
        <Field label="Données de la commande (JSON)">
          <textarea
            className={`${inputClass} h-28 font-mono text-xs`}
            value={attributes}
            onChange={(e) => setAttributes(e.target.value)}
            spellCheck={false}
          />
        </Field>
        {error && <p className="text-sm text-red-600 dark:text-red-400">{error}</p>}
        <Button type="submit" variant="primary" className="w-full" disabled={start.isPending || !selected}>
          <Play className="size-4" /> Démarrer le workflow
        </Button>
      </form>
    </Card>
  );
}
