import { Bell, Check, FlaskConical, Send, Trash2, X } from "lucide-react";
import { useEffect, useState } from "react";
import { useBehaviours, usePending, useSimulatorActions } from "../api/queries";
import type { BehaviourKind, PendingRequest, SimulatorBehaviour } from "../api/types";
import { formatDateTime } from "../domain/time";
import { Button, Card, CardHeader, EmptyState, inputClass } from "./ui/primitives";

const BEHAVIOURS: Record<BehaviourKind, string> = {
  RESPOND: "Répond tout de suite (200)",
  ACCEPT_THEN_CALLBACK: "Acquitte puis rappelle (202 + rappel)",
  ACCEPT_AND_WAIT: "Acquitte, rappel manuel (202)",
  REJECT: "Refuse (422)",
  FAIL: "En panne (503)",
};

export function SimulatorsPage({ onOpenInstance }: { onOpenInstance: (instanceId: string) => void }) {
  const behaviours = useBehaviours();
  const pending = usePending();
  return (
    <div className="grid gap-4 xl:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
      <Card>
        <CardHeader
          title="Comportement des partenaires"
          subtitle="Démonstration uniquement : chaque opération répond selon le comportement choisi."
        />
        <div className="divide-y divide-line">
          {behaviours.data?.map((b) => <BehaviourRow key={`${b.partner}/${b.operation}`} behaviour={b} />)}
        </div>
      </Card>
      <Card>
        <CardHeader
          title="Rappels en attente"
          subtitle="Requêtes acquittées par un partenaire asynchrone, dont le rappel n'est pas encore envoyé."
        />
        {pending.data?.length === 0 ? (
          <EmptyState icon={<Bell className="size-8" />} title="Aucun rappel en attente" />
        ) : (
          <ul className="divide-y divide-line">
            {pending.data?.map((p) => <PendingRow key={p.id} request={p} onOpenInstance={onOpenInstance} />)}
          </ul>
        )}
      </Card>
    </div>
  );
}

function BehaviourRow({ behaviour }: { behaviour: SimulatorBehaviour }) {
  const { configure } = useSimulatorActions();
  const [kind, setKind] = useState(behaviour.kind);
  const [status, setStatus] = useState(behaviour.status);
  useEffect(() => {
    setKind(behaviour.kind);
    setStatus(behaviour.status);
  }, [behaviour.kind, behaviour.status]);
  const dirty = kind !== behaviour.kind || status !== behaviour.status;

  return (
    <div className="grid items-center gap-2 px-4 py-2.5 sm:grid-cols-[170px_1fr_230px_auto]">
      <div className="flex items-center gap-2">
        <FlaskConical className="size-4 text-ink-muted" />
        <div>
          <div className="text-sm font-medium">{behaviour.partner}</div>
          <div className="font-mono text-[11px] text-ink-muted">{behaviour.operation}</div>
        </div>
      </div>
      <select className={inputClass} value={kind} onChange={(e) => setKind(e.target.value as BehaviourKind)} aria-label="Comportement">
        {(Object.keys(BEHAVIOURS) as BehaviourKind[]).map((k) => (
          <option key={k} value={k}>
            {BEHAVIOURS[k]}
          </option>
        ))}
      </select>
      <input className={`${inputClass} font-mono text-xs`} value={status} onChange={(e) => setStatus(e.target.value)} aria-label="Statut renvoyé" />
      <Button
        size="sm"
        variant={dirty ? "primary" : "secondary"}
        disabled={!dirty || configure.isPending}
        onClick={() => configure.mutate({ ...behaviour, kind, status })}
      >
        <Check className="size-3.5" /> Appliquer
      </Button>
    </div>
  );
}

function PendingRow({ request, onOpenInstance }: { request: PendingRequest; onOpenInstance: (id: string) => void }) {
  const { sendCallback, forget } = useSimulatorActions();
  const [custom, setCustom] = useState("livre");
  const instanceId = request.callbackUrl.split("/api/callbacks/")[1]?.split("/")[0] ?? "";
  const isStudy = request.key.partner === "student";
  const send = (status: string) => sendCallback.mutate({ requestId: request.id, status });

  return (
    <li className="space-y-2 px-4 py-3">
      <div className="flex items-start justify-between gap-2">
        <div>
          <div className="text-sm">
            <span className="font-mono font-semibold">{request.id}</span> · {request.key.partner}/{request.key.operation}
          </div>
          <div className="text-xs text-ink-muted">
            reçu {formatDateTime(request.receivedAt)}
            {request.callbacksSent > 0 && ` · ${request.callbacksSent} rappel(s) envoyé(s) (${request.lastStatus})`}
          </div>
          <button className="cursor-pointer font-mono text-[11px] text-accent hover:underline" onClick={() => onOpenInstance(instanceId)}>
            instance {instanceId.slice(0, 8)}…
          </button>
        </div>
        <Button size="sm" variant="ghost" onClick={() => forget.mutate(request.id)} aria-label="Retirer">
          <Trash2 className="size-3.5" />
        </Button>
      </div>
      <div className="flex flex-wrap gap-2">
        {isStudy ? (
          <>
            <Button size="sm" variant="primary" onClick={() => send("commande_valide_juridique")}>
              <Check className="size-3.5" /> Valider
            </Button>
            <Button size="sm" variant="danger" onClick={() => send("commande_refusee_juridique")}>
              <X className="size-3.5" /> Refuser
            </Button>
          </>
        ) : (
          <>
            <input className={`${inputClass} w-36 font-mono text-xs`} value={custom} onChange={(e) => setCustom(e.target.value)} aria-label="Statut du rappel" />
            <Button size="sm" variant="primary" onClick={() => send(custom)}>
              <Send className="size-3.5" /> Rappeler
            </Button>
          </>
        )}
      </div>
    </li>
  );
}
