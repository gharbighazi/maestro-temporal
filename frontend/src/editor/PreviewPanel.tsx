import { keepPreviousData, useQuery } from "@tanstack/react-query";
import clsx from "clsx";
import { AlertTriangle, Check, CheckCircle2, Copy, Download, Loader2, ServerCrash, XCircle } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { api } from "../api/client";
import { Button } from "../components/ui/primitives";
import { highlight } from "./highlight";
import type { Issue } from "./validation";

type Format = "yaml" | "json";

function useDebounced<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(value), delayMs);
    return () => clearTimeout(timer);
  }, [value, delayMs]);
  return debounced;
}

/** Generated YAML / JSON, with copy and download. */
export function CodePreview({ yaml, json, fileName }: { yaml: string; json: string; fileName: string }) {
  const [format, setFormat] = useState<Format>("yaml");
  const [copied, setCopied] = useState(false);
  const code = format === "yaml" ? yaml : json;
  const lines = useMemo(() => highlight(code, format), [code, format]);

  async function copy() {
    await navigator.clipboard.writeText(code);
    setCopied(true);
    setTimeout(() => setCopied(false), 1500);
  }

  function download() {
    const blob = new Blob([code], { type: format === "yaml" ? "application/yaml" : "application/json" });
    const link = document.createElement("a");
    link.href = URL.createObjectURL(blob);
    link.download = `${fileName}.${format}`;
    link.click();
    URL.revokeObjectURL(link.href);
  }

  return (
    <div className="flex h-full min-w-0 flex-col">
      <div className="flex items-center justify-between gap-2 border-b border-line px-3 pt-2">
        <div className="flex gap-1" role="tablist">
          {(["yaml", "json"] as Format[]).map((f) => (
            <button
              key={f}
              role="tab"
              aria-selected={format === f}
              onClick={() => setFormat(f)}
              className={clsx(
                "-mb-px cursor-pointer border-b-2 px-3 py-1.5 text-sm transition",
                format === f ? "border-accent font-medium" : "border-transparent text-ink-muted hover:text-ink",
              )}
            >
              {f.toUpperCase()}
            </button>
          ))}
        </div>
        <div className="flex gap-1 pb-1.5">
          <Button size="sm" variant="ghost" onClick={copy}>
            {copied ? <Check className="size-3.5 text-emerald-500" /> : <Copy className="size-3.5" />} {copied ? "Copié" : "Copier"}
          </Button>
          <Button size="sm" variant="ghost" onClick={download}>
            <Download className="size-3.5" /> {fileName}.{format}
          </Button>
        </div>
      </div>
      <pre data-testid={`preview-${format}`} className="min-h-0 flex-1 overflow-auto bg-surface-muted p-3 font-mono text-xs leading-5">
        <code className="table">{lines}</code>
      </pre>
    </div>
  );
}

/** Immediate checks of the editor, then the verdict of the engine itself on the generated YAML. */
export function ValidationPanel({ issues, yaml, onSelectNode }: { issues: Issue[]; yaml: string; onSelectNode: (id: string) => void }) {
  const debouncedYaml = useDebounced(yaml, 500);
  const verdict = useQuery({
    queryKey: ["validate", debouncedYaml],
    queryFn: () => api.validateWorkflow(debouncedYaml),
    placeholderData: keepPreviousData,
    staleTime: Infinity,
    enabled: issues.length === 0,
  });
  const pending = verdict.isFetching || debouncedYaml !== yaml;

  return (
    <div className="flex h-full flex-col">
      <div className="border-b border-line px-4 py-2.5">
        <h3 className="text-sm font-semibold">Validation</h3>
      </div>
      <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-4 text-sm">
        {issues.length > 0 ? (
          <div>
            <p className="mb-2 flex items-center gap-1.5 font-medium text-red-700 dark:text-red-300">
              <XCircle className="size-4" /> {issues.length} problème{issues.length > 1 ? "s" : ""} à corriger
            </p>
            <ul className="space-y-1">
              {issues.map((issue, index) => (
                <li key={index}>
                  <button
                    className={clsx("w-full rounded-md px-2 py-1 text-left text-xs transition", issue.node ? "cursor-pointer hover:bg-surface-muted" : "cursor-default")}
                    onClick={() => issue.node && onSelectNode(issue.node)}
                  >
                    {issue.node && <span className="mr-1.5 rounded bg-surface-muted px-1 font-mono">{issue.node}</span>}
                    {issue.message}
                  </button>
                </li>
              ))}
            </ul>
          </div>
        ) : verdict.isError ? (
          <p className="flex items-center gap-1.5 text-amber-700 dark:text-amber-300">
            <ServerCrash className="size-4" /> Moteur injoignable : {(verdict.error as Error).message}
          </p>
        ) : !verdict.data || pending ? (
          <p className="flex items-center gap-1.5 text-ink-muted">
            <Loader2 className="size-4 animate-spin" /> Vérification par le moteur…
          </p>
        ) : verdict.data.valid ? (
          <div className="space-y-2">
            <p className="flex items-center gap-1.5 font-medium text-emerald-700 dark:text-emerald-300" data-testid="engine-verdict">
              <CheckCircle2 className="size-4" /> Le moteur accepte ce workflow
            </p>
            <p className="text-xs text-ink-muted">
              Le YAML a été vérifié avec exactement les règles utilisées pour charger le catalogue : il peut être ajouté tel quel dans{" "}
              <code className="font-mono">workflows/</code>.
            </p>
            {verdict.data.warnings.map((warning) => (
              <p key={warning} className="flex items-start gap-1.5 text-xs text-amber-700 dark:text-amber-300">
                <AlertTriangle className="mt-0.5 size-3.5 shrink-0" /> {warning}
              </p>
            ))}
          </div>
        ) : (
          <div className="space-y-1.5">
            <p className="flex items-center gap-1.5 font-medium text-red-700 dark:text-red-300" data-testid="engine-verdict">
              <XCircle className="size-4" /> Le moteur refuse ce workflow
            </p>
            {verdict.data.errors.map((error) => (
              <p key={error} className="font-mono text-xs">
                {error}
              </p>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
