const dateTime = new Intl.DateTimeFormat("fr-FR", { dateStyle: "short", timeStyle: "medium" });
const time = new Intl.DateTimeFormat("fr-FR", { timeStyle: "medium" });

export const formatDateTime = (iso: string | null | undefined): string => (iso ? dateTime.format(new Date(iso)) : "");

export const formatTime = (iso: string): string => time.format(new Date(iso));

/** "dans 2 j 4 h", "dans 3 min 12 s", or "échéance atteinte". */
export function formatRemaining(deadline: string, now: number = Date.now()): string {
  const ms = new Date(deadline).getTime() - now;
  if (ms <= 0) return "échéance atteinte";
  const total = Math.floor(ms / 1000);
  const days = Math.floor(total / 86_400);
  const hours = Math.floor((total % 86_400) / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const seconds = total % 60;
  if (days > 0) return `dans ${days} j ${hours} h`;
  if (hours > 0) return `dans ${hours} h ${minutes} min`;
  if (minutes > 0) return `dans ${minutes} min ${seconds} s`;
  return `dans ${seconds} s`;
}

/** ISO-8601 duration (PT60S, P3D) in French. */
export function formatDuration(iso: string | null): string {
  if (!iso) return "";
  const match = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$/.exec(iso);
  if (!match) return iso;
  const [, d, h, m, s] = match;
  return [d && `${d} j`, h && `${h} h`, m && `${m} min`, s && `${Number(s)} s`].filter(Boolean).join(" ") || "0 s";
}
