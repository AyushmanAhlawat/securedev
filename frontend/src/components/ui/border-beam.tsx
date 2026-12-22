import { cn } from "@/lib/utils";

/**
 * A light that travels around a card's border (same idea as Magic UI's Border Beam).
 * Put it as the last child of a `relative` element with rounded corners.
 * Stops automatically when the user asks for reduced motion.
 */
export function BorderBeam({ className }: { className?: string }) {
  return (
    <div
      aria-hidden="true"
      className={cn(
        "pointer-events-none absolute inset-0 rounded-[inherit] border border-transparent animate-beam",
        "[background:conic-gradient(from_var(--beam-angle),transparent_80%,var(--color-action)_90%,var(--color-context)_95%,transparent)_border-box]",
        "[mask:linear-gradient(#000_0_0)_padding-box_exclude,linear-gradient(#000_0_0)_border-box]",
        className,
      )}
    />
  );
}

/** Faint grid behind hero sections (same idea as Magic UI's Grid Pattern). */
export function GridPattern({ className }: { className?: string }) {
  return (
    <div
      aria-hidden="true"
      className={cn(
        "pointer-events-none absolute inset-0 opacity-40",
        "[background-image:linear-gradient(var(--color-line)_1px,transparent_1px),linear-gradient(90deg,var(--color-line)_1px,transparent_1px)] [background-size:48px_48px]",
        "[mask-image:radial-gradient(ellipse_at_top,#000_20%,transparent_70%)]",
        className,
      )}
    />
  );
}
