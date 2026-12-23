import { afterEach, describe, expect, it, vi } from "vitest";
import { connectMessage, readChannelMessage, readConnectMessage, startPolling } from "@/lib/github-popup";

const ORIGIN = "http://localhost:5173";

function messageEvent(data: unknown, origin: string, source: unknown) {
  return { data, origin, source } as unknown as MessageEvent;
}

describe("messages from the GitHub window", () => {
  const popup = {} as Window;

  it("accepts only our origin, the window we opened, our source tag and a known result", () => {
    expect(readConnectMessage(messageEvent(connectMessage("installed"), ORIGIN, popup), popup, ORIGIN)).toBe("installed");
    expect(readConnectMessage(messageEvent(connectMessage("installed"), "https://evil.example", popup), popup, ORIGIN)).toBeNull();
    expect(readConnectMessage(messageEvent(connectMessage("installed"), ORIGIN, {} as Window), popup, ORIGIN)).toBeNull();
    expect(readConnectMessage(messageEvent(connectMessage("installed"), ORIGIN, popup), null, ORIGIN)).toBeNull();
    expect(readConnectMessage(messageEvent({ source: "other", result: "installed" }, ORIGIN, popup), popup, ORIGIN)).toBeNull();
    expect(readConnectMessage(messageEvent({ source: "securedev-github-connect", result: "token-abc" }, ORIGIN, popup),
      popup, ORIGIN)).toBeNull();
    expect(readConnectMessage(messageEvent("installed", ORIGIN, popup), popup, ORIGIN)).toBeNull();
  });

  it("checks the origin of channel messages too", () => {
    expect(readChannelMessage(messageEvent(connectMessage("denied"), ORIGIN, null), ORIGIN)).toBe("denied");
    expect(readChannelMessage(messageEvent(connectMessage("denied"), "https://evil.example", null), ORIGIN)).toBeNull();
  });

  it("the message carries only a source tag and the result code", () => {
    expect(Object.keys(connectMessage("installed")).sort()).toEqual(["result", "source"]);
  });
});

describe("polling the server", () => {
  afterEach(() => vi.useRealTimers());

  it("asks every interval, one question at a time, and stops when there is nothing left to wait for", async () => {
    vi.useFakeTimers();
    const answers = [true, true, false];
    const tick = vi.fn(() => Promise.resolve(answers.shift() ?? true));
    startPolling(tick, { intervalMs: 3000, isVisible: () => true, immediate: true });
    await vi.advanceTimersByTimeAsync(0);
    expect(tick).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(6000);
    expect(tick).toHaveBeenCalledTimes(3);
    await vi.advanceTimersByTimeAsync(30_000);
    expect(tick).toHaveBeenCalledTimes(3);
  });

  it("stop() ends it at once, and a failed question is simply asked again", async () => {
    vi.useFakeTimers();
    const tick = vi.fn(() => Promise.reject(new Error("offline")));
    const stop = startPolling(tick, { intervalMs: 3000, isVisible: () => true });
    await vi.advanceTimersByTimeAsync(9000);
    expect(tick).toHaveBeenCalledTimes(3);
    stop();
    await vi.advanceTimersByTimeAsync(30_000);
    expect(tick).toHaveBeenCalledTimes(3);
  });

  it("asks nothing while the tab is hidden and resumes when it is visible again", async () => {
    vi.useFakeTimers();
    let visible = false;
    const tick = vi.fn(() => Promise.resolve(true));
    startPolling(tick, { intervalMs: 3000, isVisible: () => visible });
    await vi.advanceTimersByTimeAsync(30_000);
    expect(tick).not.toHaveBeenCalled();
    visible = true;
    await vi.advanceTimersByTimeAsync(3000);
    expect(tick).toHaveBeenCalledTimes(1);
  });
});
