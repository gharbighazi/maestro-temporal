import clsx from "clsx";
import { Activity, FlaskConical, History, ListTree, PencilRuler, Radio } from "lucide-react";
import { useState, type ReactNode } from "react";
import { useInstances, useLiveUpdates, usePending, type LiveStatus } from "./api/queries";
import { InstanceList } from "./components/InstanceList";
import { InstanceView } from "./components/InstanceView";
import { SimulatorsPage } from "./components/SimulatorsPage";
import { StartOrderForm } from "./components/StartOrderForm";
import { EditorPage, type OpenRequest } from "./editor/EditorPage";
import { VersionsPage } from "./editor/VersionsPage";

type Page = "instances" | "editor" | "versions" | "simulators";

export function App() {
  const live = useLiveUpdates();
  const instances = useInstances();
  const pending = usePending();
  const [page, setPage] = useState<Page>("instances");
  const [chosenId, setChosenId] = useState<string | null>(null);
  const [openRequest, setOpenRequest] = useState<OpenRequest | null>(null);

  const openInEditor = (code: string, version: number) => {
    setOpenRequest({ code, version, nonce: Date.now() });
    setPage("editor");
  };
  const selectedId = chosenId ?? instances.data?.[0]?.id ?? null;

  const openInstance = (id: string) => {
    setChosenId(id);
    setPage("instances");
  };

  return (
    <div className="flex min-h-screen flex-col">
      <header className="sticky top-0 z-10 border-b border-line bg-surface/80 backdrop-blur">
        <div className="mx-auto flex max-w-[1600px] items-center gap-6 px-4 py-2.5">
          <div className="flex items-center gap-2">
            <div className="flex size-8 items-center justify-center rounded-lg bg-accent text-white">
              <Activity className="size-4.5" />
            </div>
            <div className="leading-tight">
              <div className="text-sm font-semibold">Maestro</div>
              <div className="text-[11px] text-ink-muted">Suivi des workflows</div>
            </div>
          </div>
          <nav className="flex gap-1">
            <NavButton active={page === "instances"} onClick={() => setPage("instances")} icon={<ListTree className="size-4" />}>
              Instances
            </NavButton>
            <NavButton active={page === "editor"} onClick={() => setPage("editor")} icon={<PencilRuler className="size-4" />}>
              Éditeur
            </NavButton>
            <NavButton active={page === "versions"} onClick={() => setPage("versions")} icon={<History className="size-4" />}>
              Versions
            </NavButton>
            <NavButton active={page === "simulators"} onClick={() => setPage("simulators")} icon={<FlaskConical className="size-4" />}>
              Simulateurs
              {(pending.data?.length ?? 0) > 0 && (
                <span className="ml-1 rounded-full bg-amber-500 px-1.5 text-[10px] font-semibold text-white">{pending.data?.length}</span>
              )}
            </NavButton>
          </nav>
          <LiveIndicator status={live} />
        </div>
      </header>

      <main className="mx-auto w-full max-w-[1600px] flex-1 p-4">
        {page === "instances" ? (
          <div className="grid gap-4 lg:grid-cols-[360px_minmax(0,1fr)]">
            <div className="flex flex-col gap-4 lg:sticky lg:top-[68px] lg:h-[calc(100vh-84px)]">
              <StartOrderForm onStarted={setChosenId} />
              <InstanceList selectedId={selectedId} onSelect={setChosenId} />
            </div>
            <InstanceView instanceId={selectedId} />
          </div>
        ) : page === "editor" ? (
          <EditorPage openRequest={openRequest} />
        ) : page === "versions" ? (
          <VersionsPage onOpenInEditor={openInEditor} />
        ) : (
          <SimulatorsPage onOpenInstance={openInstance} />
        )}
      </main>
    </div>
  );
}

function NavButton({ active, onClick, icon, children }: { active: boolean; onClick: () => void; icon: ReactNode; children: ReactNode }) {
  return (
    <button
      onClick={onClick}
      className={clsx(
        "flex cursor-pointer items-center gap-1.5 rounded-lg px-3 py-1.5 text-sm transition",
        active ? "bg-surface-muted font-medium text-ink" : "text-ink-muted hover:text-ink",
      )}
    >
      {icon}
      {children}
    </button>
  );
}

const LIVE_LABELS: Record<LiveStatus, string> = { connecting: "Connexion…", live: "Temps réel", reconnecting: "Reconnexion…" };

function LiveIndicator({ status }: { status: LiveStatus }) {
  return (
    <div className="ml-auto flex items-center gap-1.5 text-xs text-ink-muted" role="status">
      <Radio className={clsx("size-3.5", status === "live" ? "text-emerald-500" : "text-amber-500")} />
      {LIVE_LABELS[status]}
    </div>
  );
}
