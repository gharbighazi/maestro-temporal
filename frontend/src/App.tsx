import clsx from "clsx";
import { Activity, FlaskConical, History, ListTree, PencilRuler } from "lucide-react";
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
      <header className="sticky top-0 z-20 border-b border-line bg-surface/90 backdrop-blur-md">
        <div className="mx-auto flex max-w-[1600px] flex-wrap items-center gap-x-6 gap-y-2 px-4 py-3 md:px-6">
          <div className="flex items-center gap-2.5">
            <div className="flex size-9 items-center justify-center rounded-xl bg-primary text-ink shadow-sm">
              <Activity className="size-5" strokeWidth={2.25} />
            </div>
            <div className="leading-tight">
              <div className="text-[15px] font-semibold tracking-tight">Maestro</div>
              <div className="text-[11px] text-ink-muted">Orchestration des workflows</div>
            </div>
          </div>
          <nav className="order-last grid w-full grid-cols-4 gap-1 sm:flex sm:w-auto sm:overflow-x-auto md:order-none" aria-label="Navigation principale">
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
                <span className="absolute top-0.5 right-1 rounded-full bg-apricot px-1.5 text-[10px] font-semibold text-ink sm:static sm:ml-0.5">{pending.data?.length}</span>
              )}
            </NavButton>
          </nav>
          <LiveIndicator status={live} />
        </div>
      </header>

      <main className="mx-auto w-full max-w-[1600px] flex-1 px-4 py-5 md:px-6 md:py-6">
        <PageTitle page={page} />
        {page === "instances" ? (
          <div className="grid gap-4 lg:grid-cols-[360px_minmax(0,1fr)]">
            <div className="flex flex-col gap-4 lg:sticky lg:top-[84px] lg:h-[calc(100vh-108px)]">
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
      aria-current={active ? "page" : undefined}
      className={clsx(
        "relative flex shrink-0 cursor-pointer flex-col items-center gap-0.5 rounded-lg px-1 py-1.5 text-[11px] transition-colors sm:flex-row sm:gap-2 sm:px-3 sm:py-2 sm:text-sm",
        active ? "bg-peach font-semibold text-ink" : "text-ink-muted hover:bg-cream hover:text-ink",
      )}
    >
      <span className={active ? "text-accent" : undefined}>{icon}</span>
      {children}
    </button>
  );
}

const PAGE_TITLES: Record<Page, [string, string]> = {
  instances: ["Instances", "Suivez en temps réel l'avancement de chaque commande dans son workflow."],
  editor: ["Éditeur de workflows", "Composez un workflow, vérifiez-le avec le moteur, puis déployez-le."],
  versions: ["Versions", "Historique de chaque workflow : ce qui est en service, en préparation, et ce qui a changé."],
  simulators: ["Simulateurs", "Partenaires simulés pour la démonstration : choisissez leur comportement, envoyez les rappels."],
};

function PageTitle({ page }: { page: Page }) {
  const [title, description] = PAGE_TITLES[page];
  return (
    <div className="mb-5">
      <h1 className="text-xl font-semibold tracking-tight md:text-2xl">{title}</h1>
      <p className="mt-1 text-sm text-ink-muted">{description}</p>
    </div>
  );
}

const LIVE_LABELS: Record<LiveStatus, string> = { connecting: "Connexion…", live: "Temps réel", reconnecting: "Reconnexion…" };

function LiveIndicator({ status }: { status: LiveStatus }) {
  return (
    <div className="ml-auto flex items-center gap-2 rounded-full border border-line bg-cream px-3 py-1 text-xs text-ink-muted" role="status">
      <span className="relative flex size-2">
        {status === "live" && <span className="absolute inline-flex size-full animate-ping rounded-full bg-success opacity-40" />}
        <span className={clsx("relative inline-flex size-2 rounded-full", status === "live" ? "bg-success" : "bg-secondary")} />
      </span>
      {LIVE_LABELS[status]}
    </div>
  );
}
