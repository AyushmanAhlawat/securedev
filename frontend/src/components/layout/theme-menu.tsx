import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { Check, SunMoon } from "lucide-react";
import { THEMES, applyTheme, getSavedTheme, type ThemeId } from "@/lib/theme";
import { cn } from "@/lib/utils";

/** Icon button that opens a small menu of the three themes. Arrow keys move, Enter picks, Esc closes. */
export function ThemeMenu({ align = "right" }: { align?: "left" | "right" }) {
  const [theme, setTheme] = useState<ThemeId>(getSavedTheme);
  const [open, setOpen] = useState(false);
  const wrap = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const items = useRef<(HTMLButtonElement | null)[]>([]);

  useEffect(() => applyTheme(theme), [theme]);

  useEffect(() => {
    if (!open) return;
    items.current[THEMES.findIndex((t) => t.id === theme)]?.focus();
    const onDown = (e: PointerEvent) => { if (!wrap.current?.contains(e.target as Node)) setOpen(false); };
    document.addEventListener("pointerdown", onDown);
    return () => document.removeEventListener("pointerdown", onDown);
  }, [open, theme]);

  const onMenuKey = (e: KeyboardEvent) => {
    const i = items.current.findIndex((el) => el === document.activeElement);
    if (e.key === "ArrowDown") { e.preventDefault(); items.current[(i + 1) % THEMES.length]?.focus(); }
    if (e.key === "ArrowUp") { e.preventDefault(); items.current[(i - 1 + THEMES.length) % THEMES.length]?.focus(); }
    if (e.key === "Escape" || e.key === "Tab") { setOpen(false); if (e.key === "Escape") button.current?.focus(); }
  };

  return (
    <div ref={wrap} className="relative">
      <button
        ref={button}
        type="button"
        aria-label="Change theme"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen((o) => !o)}
        className="grid size-10 cursor-pointer place-items-center rounded-lg border border-line text-ink hover:bg-selected"
      >
        <SunMoon className="size-[18px]" aria-hidden="true" />
      </button>
      {open && (
        <div
          role="menu"
          aria-label="Theme"
          onKeyDown={onMenuKey}
          className={cn(
            "absolute z-50 mt-2 w-60 rounded-xl border border-line bg-panel p-1.5 shadow-2xl shadow-black/30 animate-fade-up [animation-duration:150ms]",
            align === "right" ? "right-0" : "left-0",
          )}
        >
          <p className="px-2.5 pb-1.5 pt-1 text-xs font-semibold text-muted">Theme</p>
          {THEMES.map((t, i) => (
            <button
              key={t.id}
              ref={(el) => { items.current[i] = el; }}
              type="button"
              role="menuitemradio"
              aria-checked={theme === t.id}
              onClick={() => { setTheme(t.id); setOpen(false); button.current?.focus(); }}
              className="flex w-full cursor-pointer items-center gap-3 rounded-lg px-2.5 py-2.5 text-left text-sm text-ink hover:bg-selected focus:bg-selected focus:outline-none"
            >
              <span className="flex -space-x-1.5" aria-hidden="true">
                {t.swatch.map((c) => (
                  <span key={c} className="size-4 rounded-full border border-line" style={{ background: c }} />
                ))}
              </span>
              <span className="flex-1">
                {t.name}
                <span className="block text-xs text-muted">{t.mode}</span>
              </span>
              {theme === t.id && <Check className="size-4 text-action" aria-hidden="true" />}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
