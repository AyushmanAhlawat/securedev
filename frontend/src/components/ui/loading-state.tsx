import { cn } from "@/lib/utils";

/** "Loading…" in one place: a polite live region, centred on the screen or inside a card. */
export function LoadingState({ label, fullScreen = false }: { label: string; fullScreen?: boolean }) {
  return (
    <p role="status" className={cn("text-center text-sm text-muted", fullScreen ? "grid min-h-screen place-items-center px-6" : "px-5 py-8")}>
      {label}
    </p>
  );
}
