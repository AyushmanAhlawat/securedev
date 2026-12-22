export const THEMES = [
  { id: "midnight-teal", name: "Midnight Teal", mode: "Dark", swatch: ["#0B1020", "#2DD4BF", "#A78BFA"] },
  { id: "graphite-amber", name: "Graphite Amber", mode: "Dark", swatch: ["#121214", "#F5A524", "#7AA2F7"] },
  { id: "paper-blue", name: "Paper Blue", mode: "Light", swatch: ["#F6F5F2", "#1D4ED8", "#0F766E"] },
] as const;

export type ThemeId = (typeof THEMES)[number]["id"];
const KEY = "securedev-theme";

export function getSavedTheme(): ThemeId {
  try {
    const saved = localStorage.getItem(KEY);
    if (THEMES.some((t) => t.id === saved)) return saved as ThemeId;
  } catch {
    /* storage blocked: use default */
  }
  return "midnight-teal";
}

export function applyTheme(id: ThemeId) {
  document.documentElement.dataset.theme = id;
  try {
    localStorage.setItem(KEY, id);
  } catch {
    /* ignore */
  }
}
