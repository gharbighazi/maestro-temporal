import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./App";
import "@fontsource-variable/inter";
import "./index.css";

// Data is refreshed by the server-sent events; polling is only a safety net if the stream drops.
const queryClient = new QueryClient({
  defaultOptions: { queries: { refetchInterval: 15_000, refetchOnWindowFocus: true, retry: 1 } },
});

const root = document.getElementById("root");
if (!root) throw new Error("Missing #root element");

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <App />
    </QueryClientProvider>
  </StrictMode>,
);
