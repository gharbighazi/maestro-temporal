import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { api } from "./client";
import type { SimulatorBehaviour } from "./types";

export const keys = {
  workflows: ["workflows"] as const,
  instances: ["instances"] as const,
  instance: (id: string) => ["instances", id] as const,
  simulators: ["simulators"] as const,
};

export const useWorkflows = () => useQuery({ queryKey: keys.workflows, queryFn: api.workflows });

export const useHistories = () => useQuery({ queryKey: ["histories"], queryFn: api.histories });

export const useVersion = (code: string | null, version: number | null) =>
  useQuery({
    queryKey: ["version", code, version],
    queryFn: () => api.version(code ?? "", version ?? 0),
    enabled: code !== null && version !== null,
  });

/** Saving and publishing change the workflows the engine runs: refresh every list that shows them. */
export function useVersionActions() {
  const client = useQueryClient();
  const refresh = async () => {
    await Promise.all([
      client.invalidateQueries({ queryKey: ["histories"] }),
      client.invalidateQueries({ queryKey: ["version"] }),
      client.invalidateQueries({ queryKey: keys.workflows }),
    ]);
  };
  return {
    saveDraft: useMutation({ mutationFn: (input: { source: string; comment: string }) => api.saveDraft(input.source, input.comment), onSuccess: refresh }),
    publish: useMutation({
      mutationFn: (input: { code: string; version: number; comment: string }) => api.publish(input.code, input.version, input.comment),
      onSuccess: refresh,
    }),
    deleteDraft: useMutation({ mutationFn: (input: { code: string; version: number }) => api.deleteDraft(input.code, input.version), onSuccess: refresh }),
  };
}

export const useCatalogue = () => useQuery({ queryKey: ["catalogue"], queryFn: api.catalogue, staleTime: Infinity });

export const useInstances = () => useQuery({ queryKey: keys.instances, queryFn: api.instances });

export const useInstance = (id: string | null) =>
  useQuery({ queryKey: keys.instance(id ?? ""), queryFn: () => api.instance(id ?? ""), enabled: id !== null });

export const useBehaviours = () => useQuery({ queryKey: [...keys.simulators, "behaviours"], queryFn: api.behaviours });

export const usePending = () => useQuery({ queryKey: [...keys.simulators, "pending"], queryFn: api.pending });

export function useStartWorkflow() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { code: string; orderId: string; attributes: Record<string, string> }) =>
      api.startWorkflow(input.code, input.orderId, input.attributes),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.instances }),
  });
}

export function useSimulatorActions() {
  const client = useQueryClient();
  const refresh = () => client.invalidateQueries({ queryKey: keys.simulators });
  return {
    configure: useMutation({ mutationFn: (b: SimulatorBehaviour) => api.configureBehaviour(b), onSuccess: refresh }),
    sendCallback: useMutation({
      mutationFn: (input: { requestId: string; status: string }) => api.sendCallback(input.requestId, input.status),
      onSuccess: refresh,
    }),
    forget: useMutation({ mutationFn: (requestId: string) => api.forgetPending(requestId), onSuccess: refresh }),
  };
}

export type LiveStatus = "connecting" | "live" | "reconnecting";

/**
 * Subscribes to the server-sent events of Maestro: each `instance-changed` event invalidates the
 * cached data, so every visible screen refreshes itself.
 */
export function useLiveUpdates(): LiveStatus {
  const client = useQueryClient();
  const [status, setStatus] = useState<LiveStatus>("connecting");

  useEffect(() => {
    const events = new EventSource("/api/events");
    events.addEventListener("connected", () => setStatus("live"));
    events.addEventListener("instance-changed", (event) => {
      const id = (event as MessageEvent<string>).data;
      void client.invalidateQueries({ queryKey: keys.instances, exact: true });
      void client.invalidateQueries({ queryKey: keys.instance(id) });
      void client.invalidateQueries({ queryKey: keys.simulators });
    });
    events.onerror = () => setStatus("reconnecting");
    return () => events.close();
  }, [client]);

  return status;
}
