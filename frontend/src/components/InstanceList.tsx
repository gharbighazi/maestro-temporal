import clsx from "clsx";
import { Inbox, Search } from "lucide-react";
import { useMemo, useState, type ReactNode } from "react";
import { useInstances } from "../api/queries";
import type { InstanceStatus } from "../api/types";
import { INSTANCE_STATUSES, isFinal } from "../domain/states";
import { formatDateTime } from "../domain/time";
import { Badge, Card, CardHeader, Countdown, EmptyState, inputClass } from "./ui/primitives";

export function InstanceList({ selectedId, onSelect }: { selectedId: string | null; onSelect: (id: string) => void }) {
  const instances = useInstances();
  const [status, setStatus] = useState<InstanceStatus | "">("");
  const [search, setSearch] = useState("");

  const counts = useMemo(() => {
    const result = new Map<InstanceStatus, number>();
    for (const i of instances.data ?? []) result.set(i.status, (result.get(i.status) ?? 0) + 1);
    return result;
  }, [instances.data]);

  const visible = (instances.data ?? []).filter(
    (i) => (!status || i.status === status) && (!search || i.orderId.toLowerCase().includes(search.toLowerCase())),
  );

  return (
    <Card className="flex min-h-0 flex-col">
      <CardHeader title="Instances" subtitle={`${instances.data?.length ?? 0} au total`} />
      <div className="space-y-2 border-b border-line p-3">
        <div className="relative">
          <Search className="pointer-events-none absolute top-2 left-2.5 size-4 text-ink-muted" />
          <input className={`${inputClass} pl-8`} placeholder="Rechercher une commande" value={search} onChange={(e) => setSearch(e.target.value)} />
        </div>
        <div className="flex flex-wrap gap-1">
          <FilterChip active={status === ""} onClick={() => setStatus("")}>
            Toutes
          </FilterChip>
          {(Object.keys(INSTANCE_STATUSES) as InstanceStatus[])
            .filter((s) => counts.has(s))
            .map((s) => (
              <FilterChip key={s} active={status === s} onClick={() => setStatus(s)}>
                {INSTANCE_STATUSES[s].label} · {counts.get(s)}
              </FilterChip>
            ))}
        </div>
      </div>
      <ul className="min-h-0 flex-1 divide-y divide-line overflow-y-auto">
        {visible.length === 0 && (
          <li>
            <EmptyState icon={<Inbox className="size-8" />} title="Aucune instance">
              Démarrez une commande pour lancer un workflow.
            </EmptyState>
          </li>
        )}
        {visible.map((i) => (
          <li key={i.id}>
            <button
              onClick={() => onSelect(i.id)}
              className={clsx(
                "flex w-full cursor-pointer flex-col gap-1 px-4 py-2.5 text-left transition hover:bg-surface-muted",
                i.id === selectedId && "bg-accent/8 shadow-[inset_3px_0_0_var(--accent)]",
              )}
            >
              <div className="flex items-center justify-between gap-2">
                <span className="truncate font-semibold">{i.orderId}</span>
                <Badge tone={INSTANCE_STATUSES[i.status]} />
              </div>
              <div className="flex items-center justify-between gap-2 text-xs text-ink-muted">
                <span className="truncate">
                  {i.workflow} v{i.version} · <span className="font-mono">{i.orderStatus}</span>
                </span>
                <span className="shrink-0">
                  {i.nextWakeUp && !isFinal(i.status) ? (
                    <Countdown deadline={i.nextWakeUp} />
                  ) : (
                    formatDateTime(i.startedAt)
                  )}
                </span>
              </div>
            </button>
          </li>
        ))}
      </ul>
    </Card>
  );
}

function FilterChip({ active, onClick, children }: { active: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button
      onClick={onClick}
      className={clsx(
        "cursor-pointer rounded-full border px-2.5 py-0.5 text-xs transition",
        active ? "border-accent bg-accent text-white" : "border-line text-ink-muted hover:bg-surface-muted",
      )}
    >
      {children}
    </button>
  );
}
