import type { ReactNode } from "react";
import { cn } from "@/lib/utils";

const TONES = {
  info: "border-line bg-panel text-ink",
  warn: "border-warn/40 bg-warn/10 text-ink",
  bad: "border-bad/40 bg-bad/10 text-ink",
  ok: "border-ok/40 bg-ok/10 text-ink",
} as const;

/** A message box; the tone only picks theme tokens. */
export function Notice({ tone = "info", title, children, className }: {
  tone?: keyof typeof TONES;
  title?: ReactNode;
  children?: ReactNode;
  className?: string;
}) {
  return (
    <div role={tone === "bad" ? "alert" : "status"} className={cn("rounded-xl border p-4 text-sm", TONES[tone], className)}>
      {title && <p className="font-semibold">{title}</p>}
      {children && <div className={cn("text-muted", title && "mt-1")}>{children}</div>}
    </div>
  );
}
