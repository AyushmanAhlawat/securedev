import * as React from "react";
import { cn } from "@/lib/utils";

/** Keyboard shortcut chip, e.g. <Kbd>Ctrl K</Kbd>. */
export function Kbd({ className, ...props }: React.HTMLAttributes<HTMLElement>) {
  return (
    <kbd
      className={cn("rounded border border-current px-1.5 py-px font-mono text-[11px] font-normal opacity-80", className)}
      {...props}
    />
  );
}
