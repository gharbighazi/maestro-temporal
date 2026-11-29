import { useCallback, useEffect, useState } from "react";
import { emptyDraft, type DraftWorkflow } from "./draft";

const STORAGE_KEY = "maestro.editor.draft";
const MAX_HISTORY = 100;

function loadSaved(): DraftWorkflow {
  try {
    const saved = localStorage.getItem(STORAGE_KEY);
    if (saved) return JSON.parse(saved) as DraftWorkflow;
  } catch {
    // storage unavailable or corrupted: start from scratch
  }
  return emptyDraft();
}

/**
 * The draft being edited, with undo/redo. It is kept in the browser (per user, per device),
 * so that a reload does not lose the work in progress.
 */
export function useDraftHistory() {
  const [history, setHistory] = useState(() => ({ past: [] as DraftWorkflow[], present: loadSaved(), future: [] as DraftWorkflow[] }));

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(history.present));
    } catch {
      // not persisted: the editor still works
    }
  }, [history.present]);

  /** `record: false` for continuous changes (a node being dragged) that must not flood the history. */
  const update = useCallback((change: (draft: DraftWorkflow) => DraftWorkflow, record = true) => {
    setHistory((h) => {
      const next = change(h.present);
      if (next === h.present) return h;
      return record ? { past: [...h.past, h.present].slice(-MAX_HISTORY), present: next, future: [] } : { ...h, present: next };
    });
  }, []);

  const undo = useCallback(() => {
    setHistory((h) => {
      const previous = h.past.at(-1);
      return previous ? { past: h.past.slice(0, -1), present: previous, future: [h.present, ...h.future] } : h;
    });
  }, []);

  const redo = useCallback(() => {
    setHistory((h) => {
      const [next, ...rest] = h.future;
      return next ? { past: [...h.past, h.present], present: next, future: rest } : h;
    });
  }, []);

  return { draft: history.present, update, undo, redo, canUndo: history.past.length > 0, canRedo: history.future.length > 0 };
}
