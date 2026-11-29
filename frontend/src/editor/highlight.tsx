import type { ReactNode } from "react";

/** Minimal colouring of YAML / JSON (keys, strings, numbers, booleans, comments): no dependency needed. */
export function highlight(code: string, language: "yaml" | "json"): ReactNode[] {
  return code.split("\n").map((line, index) => (
    <div key={index} className="table-row">
      <span className="table-cell select-none pr-4 text-right text-ink-muted/50">{index + 1}</span>
      <span className="table-cell whitespace-pre">{language === "yaml" ? yamlLine(line) : jsonLine(line)}</span>
    </div>
  ));
}

const KEY = "text-sky-700 dark:text-sky-300";
const STRING = "text-emerald-700 dark:text-emerald-300";
const LITERAL = "text-violet-700 dark:text-violet-300";
const COMMENT = "text-ink-muted italic";

function value(text: string): ReactNode {
  const trimmed = text.trim();
  if (!trimmed) return text;
  if (/^(true|false|null|-?\d+(\.\d+)?)[,]?$/.test(trimmed)) return <span className={LITERAL}>{text}</span>;
  if (/^[[{]/.test(trimmed)) return <span>{text}</span>;
  return <span className={STRING}>{text}</span>;
}

function yamlLine(line: string): ReactNode {
  if (/^\s*#/.test(line)) return <span className={COMMENT}>{line}</span>;
  const match = /^(\s*(?:- )?)([^:\s][^:]*?):(\s.*)?$/.exec(line);
  if (!match) return line.trim().startsWith("- ") ? <>{line.slice(0, line.indexOf("- ") + 2)}{value(line.slice(line.indexOf("- ") + 2))}</> : line;
  const [, indent, key, rest = ""] = match;
  return (
    <>
      {indent}
      <span className={KEY}>{key}</span>:{value(rest)}
    </>
  );
}

function jsonLine(line: string): ReactNode {
  const match = /^(\s*)("[^"]*")(:\s*)(.*)$/.exec(line);
  if (!match) return value(line);
  const [, indent, key, colon, rest = ""] = match;
  return (
    <>
      {indent}
      <span className={KEY}>{key}</span>
      {colon}
      {value(rest)}
    </>
  );
}
