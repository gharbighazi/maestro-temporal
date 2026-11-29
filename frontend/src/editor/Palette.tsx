import { ArrowLeftRight, GripVertical, Plus, Undo2, Zap } from "lucide-react";
import type { CanonicalNode } from "../api/types";
import { formatDuration } from "../domain/time";
import { CANONICAL_DRAG_TYPE } from "./EditorCanvas";

/** Canonical nodes of the catalogue, grouped by partner, to drag onto the canvas. */
export function Palette({ catalogue, onAdd }: { catalogue: CanonicalNode[]; onAdd: (canonical: CanonicalNode) => void }) {
  const partners = [...new Set(catalogue.map((c) => c.partner))].sort();
  return (
    <div className="flex h-full flex-col">
      <div className="border-b border-line px-4 py-3.5">
        <h3 className="text-sm font-semibold">Palette</h3>
        <p className="text-xs text-ink-muted">Nœuds canoniques du catalogue</p>
      </div>
      <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-3">
        {partners.map((partner) => (
          <div key={partner}>
            <p className="mb-1.5 text-[11px] font-semibold tracking-wide text-ink-muted uppercase">{partner}</p>
            <div className="space-y-1.5">
              {catalogue
                .filter((c) => c.partner === partner)
                .map((canonical) => (
                  <div
                    key={canonical.code}
                    draggable
                    onDragStart={(event) => {
                      event.dataTransfer.setData(CANONICAL_DRAG_TYPE, canonical.code);
                      event.dataTransfer.effectAllowed = "copy";
                    }}
                    data-testid={`palette-${canonical.code}`}
                    className="group flex cursor-grab items-start gap-1.5 rounded-lg border border-line bg-surface p-2.5 text-left shadow-sm transition-colors hover:border-apricot hover:bg-cream active:cursor-grabbing active:bg-peach"
                    title="Glisser sur le canevas"
                  >
                    <GripVertical className="mt-0.5 size-3.5 shrink-0 text-ink-muted/60" />
                    <div className="min-w-0 flex-1">
                      <div className="truncate text-sm font-medium">{canonical.operation}</div>
                      <div className="flex flex-wrap items-center gap-x-2 text-[11px] text-ink-muted">
                        <span className="flex items-center gap-0.5">
                          {canonical.mode === "ASYNCHRONOUS" ? <ArrowLeftRight className="size-3" /> : <Zap className="size-3" />}
                          {canonical.mode === "ASYNCHRONOUS" ? `async · ${formatDuration(canonical.callbackTimeout)}` : "sync"}
                        </span>
                        {canonical.compensation && (
                          <span className="flex items-center gap-0.5">
                            <Undo2 className="size-3" /> {canonical.compensation}
                          </span>
                        )}
                      </div>
                    </div>
                    <button
                      onClick={() => onAdd(canonical)}
                      className="cursor-pointer rounded-md p-0.5 text-ink-muted transition hover:bg-peach hover:text-accent xl:opacity-0 xl:group-hover:opacity-100"
                      aria-label={`Ajouter ${canonical.operation}`}
                    >
                      <Plus className="size-4" />
                    </button>
                  </div>
                ))}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}
