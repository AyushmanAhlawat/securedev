import { appConfig } from "@/config";

/** The only message the GitHub callback page sends its opener: a fixed source and a result code, nothing else. */
export const CONNECT_MESSAGE_SOURCE = "securedev-github-connect";

export const CONNECT_RESULTS = ["installed", "denied", "not-signed-in", "bad-state", "not-permitted",
  "github-error"] as const;
export type ConnectResult = (typeof CONNECT_RESULTS)[number];

export function isConnectResult(value: unknown): value is ConnectResult {
  return typeof value === "string" && (CONNECT_RESULTS as readonly string[]).includes(value);
}

/**
 * Same-origin channel the callback page also uses: if GitHub's pages cut the window's link to its opener
 * (Cross-Origin-Opener-Policy), postMessage cannot reach us but this still does.
 */
export const CONNECT_CHANNEL = "securedev-github-connect";

export function connectMessage(result: ConnectResult) {
  return { source: CONNECT_MESSAGE_SOURCE, result };
}

function resultOf(data: unknown): ConnectResult | null {
  const message = data as { source?: unknown; result?: unknown } | null;
  if (!message || message.source !== CONNECT_MESSAGE_SOURCE || !isConnectResult(message.result)) return null;
  return message.result;
}

/** A window message's result code, only if it comes from our own origin AND from the window we opened. */
export function readConnectMessage(event: MessageEvent, popup: Window | null, origin: string): ConnectResult | null {
  if (event.origin !== origin || popup === null || event.source !== popup) return null;
  return resultOf(event.data);
}

/** A channel message's result code (the channel is same-origin; the origin is still checked). */
export function readChannelMessage(event: MessageEvent, origin: string): ConnectResult | null {
  if (event.origin !== origin) return null;
  return resultOf(event.data);
}

/** Opens a centred window synchronously (inside the click, so it is not blocked); null when the browser blocks it. */
export function openGithubWindow(): Window | null {
  const { width, height } = appConfig.githubPopup;
  const left = Math.max(0, window.screenX + (window.outerWidth - width) / 2);
  const top = Math.max(0, window.screenY + (window.outerHeight - height) / 2);
  return window.open("about:blank", "securedev-github", `popup,width=${width},height=${height},left=${left},top=${top}`);
}

/** Sends the GitHub window to an address and brings it to the front. */
export function sendWindowTo(popup: Window, url: string) {
  popup.location.href = url;
  popup.focus?.();
}

/**
 * Calls tick every interval (one at a time) until it answers false or stop() is called. While the tab is hidden
 * nothing is asked; it resumes when the tab is visible again. A failed tick is simply tried again.
 */
export function startPolling(tick: () => Promise<boolean>, {
  intervalMs = appConfig.githubPopup.pollIntervalMs,
  isVisible = () => document.visibilityState !== "hidden",
  immediate = false,
}: { intervalMs?: number; isVisible?: () => boolean; immediate?: boolean } = {}) {
  let stopped = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const schedule = () => { if (!stopped) timer = setTimeout(run, intervalMs); };
  async function run() {
    if (stopped) return;
    if (!isVisible()) return schedule();
    let keepGoing: boolean;
    try {
      keepGoing = await tick();
    } catch {
      keepGoing = true;
    }
    if (keepGoing) schedule();
    else stopped = true;
  }
  if (immediate) timer = setTimeout(run, 0);
  else schedule();
  return () => {
    stopped = true;
    clearTimeout(timer);
  };
}
