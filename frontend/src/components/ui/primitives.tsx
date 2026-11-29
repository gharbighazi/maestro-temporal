import clsx from "clsx";
import { useEffect, useState, type ButtonHTMLAttributes, type HTMLAttributes, type ReactNode } from "react";
import type { Tone } from "../../domain/states";
import { formatRemaining } from "../../domain/time";

export function Card({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={clsx("rounded-xl border border-line bg-surface shadow-card", className)} {...props} />;
}

export function CardHeader({ title, actions, subtitle }: { title: ReactNode; subtitle?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="flex items-start justify-between gap-3 border-b border-line px-5 py-3.5">
      <div className="min-w-0">
        <h2 className="truncate text-sm font-semibold tracking-tight text-ink">{title}</h2>
        {subtitle && <p className="mt-0.5 text-xs text-ink-muted">{subtitle}</p>}
      </div>
      {actions}
    </div>
  );
}

export function Badge({ tone, children, className }: { tone: Tone; children?: ReactNode; className?: string }) {
  return (
    <span className={clsx("inline-flex items-center gap-1.5 whitespace-nowrap rounded-full border px-2.5 py-0.5 text-xs font-medium", tone.className, className)}>
      <span className="size-1.5 rounded-full" style={{ background: tone.dot }} />
      {children ?? tone.label}
    </span>
  );
}

type ButtonVariant = "primary" | "secondary" | "danger" | "ghost";

/*
 * Primary: brown text on soft orange (contrast 4.7). White text would only reach 2.5 on this orange.
 */
const BUTTON_VARIANTS: Record<ButtonVariant, string> = {
  primary: "bg-primary text-ink border-primary shadow-sm hover:bg-secondary hover:border-secondary active:bg-apricot",
  secondary: "bg-surface text-ink border-line hover:bg-peach hover:border-apricot",
  danger: "bg-surface text-danger border-danger/25 hover:bg-danger-soft hover:border-danger/40",
  ghost: "bg-transparent text-ink-muted border-transparent hover:bg-peach hover:text-ink",
};

export function Button({
  variant = "secondary",
  size = "md",
  className,
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: ButtonVariant; size?: "sm" | "md" }) {
  return (
    <button
      className={clsx(
        "inline-flex cursor-pointer items-center justify-center gap-1.5 rounded-lg border font-medium transition-colors duration-150 disabled:cursor-not-allowed disabled:opacity-45",
        size === "sm" ? "px-2.5 py-1 text-xs" : "px-3.5 py-2 text-sm",
        BUTTON_VARIANTS[variant],
        className,
      )}
      {...props}
    />
  );
}

export const inputClass =
  "w-full rounded-lg border border-line bg-surface px-3 py-2 text-sm text-ink outline-none transition-colors placeholder:text-ink-muted/70 hover:border-apricot focus:border-accent focus:ring-4 focus:ring-apricot/35";

/** Underlined tab (journal, YAML/JSON…). */
export const tabClass = (active: boolean) =>
  clsx(
    "-mb-px cursor-pointer border-b-2 px-3 py-2 text-sm transition-colors",
    active ? "border-accent font-semibold text-ink" : "border-transparent text-ink-muted hover:text-ink",
  );

/** Row of a list that can be selected (instances, workflows). */
export const selectableRowClass = (selected: boolean) =>
  clsx(
    "w-full cursor-pointer text-left transition-colors hover:bg-cream",
    selected && "bg-peach shadow-[inset_3px_0_0_var(--accent)] hover:bg-peach",
  );

/** Filter chip. */
export const chipClass = (active: boolean) =>
  clsx(
    "cursor-pointer rounded-full border px-3 py-1 text-xs font-medium transition-colors",
    active ? "border-apricot bg-peach text-ink" : "border-line bg-surface text-ink-muted hover:border-apricot hover:text-ink",
  );

/** Message banner after an action. */
export const noticeClass = (kind: "success" | "error") =>
  clsx(
    "rounded-xl border px-4 py-2.5 text-sm text-ink",
    kind === "success" ? "border-success/25 bg-success-soft" : "border-danger/25 bg-danger-soft",
  );

export function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <label className="block">
      <span className="mb-1.5 block text-xs font-medium text-ink-muted">{label}</span>
      {children}
    </label>
  );
}

/** Current time, refreshed every second (for countdowns). */
export function useNow(intervalMs = 1000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), intervalMs);
    return () => clearInterval(timer);
  }, [intervalMs]);
  return now;
}

export function Countdown({ deadline }: { deadline: string }) {
  const now = useNow();
  return <span className="tabular-nums">{formatRemaining(deadline, now)}</span>;
}

export function EmptyState({ icon, title, children }: { icon: ReactNode; title: string; children?: ReactNode }) {
  return (
    <div className="flex flex-col items-center justify-center gap-2 px-6 py-12 text-center text-ink-muted">
      <div className="flex size-14 items-center justify-center rounded-2xl bg-peach text-accent">{icon}</div>
      <p className="text-sm font-medium text-ink">{title}</p>
      {children && <div className="max-w-sm text-sm">{children}</div>}
    </div>
  );
}

export function KeyValues({ entries }: { entries: [string, ReactNode][] }) {
  return (
    <dl className="grid grid-cols-[minmax(110px,auto)_1fr] gap-x-4 gap-y-1.5 text-sm">
      {entries.map(([key, value]) => (
        <div key={key} className="contents">
          <dt className="text-ink-muted">{key}</dt>
          <dd className="min-w-0 break-words">{value}</dd>
        </div>
      ))}
    </dl>
  );
}
