import { Rocket, X } from "lucide-react";
import { useState } from "react";
import { Button, inputClass } from "../components/ui/primitives";

/** Confirms a publication: from then on, new orders use this version. */
export function PublishDialog({
  code,
  version,
  current,
  initialComment = "",
  pending,
  onConfirm,
  onCancel,
}: {
  code: string;
  version: number;
  current: number | null;
  initialComment?: string;
  pending: boolean;
  onConfirm: (comment: string) => void;
  onCancel: () => void;
}) {
  const [comment, setComment] = useState(initialComment);
  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center bg-ink/25 p-0 backdrop-blur-[2px] sm:items-center sm:p-4" role="dialog" aria-modal="true" aria-label="Déployer">
      <div className="w-full max-w-md rounded-t-2xl border border-line bg-surface p-6 shadow-pop sm:rounded-2xl">
        <div className="mb-3 flex items-start justify-between">
          <h2 className="flex items-center gap-2 font-semibold">
            <span className="flex size-8 items-center justify-center rounded-lg bg-peach text-accent"><Rocket className="size-4" /></span> Déployer {code} v{version}
          </h2>
          <Button size="sm" variant="ghost" onClick={onCancel} aria-label="Fermer">
            <X className="size-4" />
          </Button>
        </div>
        <ul className="mb-4 list-disc space-y-1 pl-5 text-sm text-ink-muted">
          <li>
            Toutes les <strong className="text-ink">nouvelles commandes</strong> utiliseront la v{version}
            {current !== null && <> à la place de la v{current}</>}.
          </li>
          <li>Les commandes en cours gardent leur version jusqu'au bout.</li>
          <li>Une version déployée ne peut plus être modifiée : les changements suivants se feront dans une nouvelle version.</li>
        </ul>
        <label className="block">
          <span className="mb-1 block text-xs font-medium text-ink-muted">Description du changement</span>
          <textarea
            className={`${inputClass} h-20`}
            value={comment}
            onChange={(e) => setComment(e.target.value)}
            placeholder="ex. ajout de l'assurance en parallèle de la réservation"
            autoFocus
          />
        </label>
        <div className="mt-4 flex justify-end gap-2">
          <Button onClick={onCancel}>Annuler</Button>
          <Button variant="primary" onClick={() => onConfirm(comment.trim())} disabled={pending}>
            <Rocket className="size-4" /> Déployer
          </Button>
        </div>
      </div>
    </div>
  );
}
