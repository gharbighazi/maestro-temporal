import type {
  CanonicalNode,
  ValidationResponse,
  InstanceDetail,
  InstanceSummary,
  PendingRequest,
  SimulatorBehaviour,
  WorkflowDefinition,
} from "./types";

export class ApiError extends Error {}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(path, { headers: { "Content-Type": "application/json" }, ...init });
  if (!response.ok) {
    let detail = response.statusText;
    try {
      const problem = (await response.json()) as { detail?: string };
      detail = problem.detail ?? detail;
    } catch {
      // body is not a problem detail
    }
    throw new ApiError(detail);
  }
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export const api = {
  workflows: () => request<WorkflowDefinition[]>("/api/workflows"),
  catalogue: () => request<CanonicalNode[]>("/api/catalogue"),
  validateWorkflow: (source: string) =>
    request<ValidationResponse>("/api/workflows/validate", {
      method: "POST",
      headers: { "Content-Type": "application/yaml" },
      body: source,
    }),
  instances: () => request<InstanceSummary[]>("/api/instances"),
  instance: (id: string) => request<InstanceDetail>(`/api/instances/${id}`),
  startWorkflow: (code: string, orderId: string, attributes: Record<string, string>) =>
    request<{ instanceId: string }>(`/api/workflows/${encodeURIComponent(code)}/instances`, {
      method: "POST",
      body: JSON.stringify({ orderId, attributes }),
    }),

  behaviours: () => request<SimulatorBehaviour[]>("/simulators/behaviours"),
  configureBehaviour: (behaviour: SimulatorBehaviour) =>
    request<void>(`/simulators/behaviours/${behaviour.partner}/${behaviour.operation}`, {
      method: "PUT",
      body: JSON.stringify(behaviour),
    }),
  pending: () => request<PendingRequest[]>("/simulators/pending"),
  sendCallback: (requestId: string, status: string) =>
    request<void>(`/simulators/pending/${requestId}/callback`, { method: "POST", body: JSON.stringify({ status }) }),
  forgetPending: (requestId: string) => request<void>(`/simulators/pending/${requestId}`, { method: "DELETE" }),
};
