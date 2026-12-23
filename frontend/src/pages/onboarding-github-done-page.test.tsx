import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { fakeApi } from "@/test/fake-api";

afterEach(cleanup);

function openDonePage(result: string) {
  const posted: { message: unknown; targetOrigin: string }[] = [];
  const broadcast: unknown[] = [];
  vi.stubGlobal("BroadcastChannel", class {
    postMessage(message: unknown) { broadcast.push(message); }
    close() {}
  });
  Object.defineProperty(window, "opener", { configurable: true,
    value: { postMessage: (message: unknown, targetOrigin: string) => posted.push({ message, targetOrigin }) } });
  const close = vi.spyOn(window, "close").mockImplementation(() => {});
  const calls = fakeApi({});
  render(<RouterProvider router={createMemoryRouter(routes, { initialEntries: [`/onboarding/github/done?result=${result}`] })} />);
  return { posted, broadcast, close, calls };
}

describe("the GitHub window's last page", () => {
  afterEach(() => Object.defineProperty(window, "opener", { configurable: true, value: null }));

  it("tells only its own origin the result code, then closes itself; it loads nothing", async () => {
    const { posted, broadcast, close, calls } = openDonePage("installed");
    await screen.findByRole("heading", { level: 1, name: "Done, you can close this window" });
    expect(posted).toEqual([{ message: { source: "securedev-github-connect", result: "installed" },
      targetOrigin: window.location.origin }]);
    expect(broadcast).toEqual([{ source: "securedev-github-connect", result: "installed" }]);
    expect(close).toHaveBeenCalled();
    expect(calls).toEqual([]);
  });

  it("anything that is not a known result code is passed on as a plain GitHub error", async () => {
    const { posted } = openDonePage("ghu_secret-looking-thing");
    await screen.findByRole("heading", { level: 1 });
    expect(posted[0]?.message).toEqual({ source: "securedev-github-connect", result: "github-error" });
  });

  it("offers to continue in this window when it cannot close", async () => {
    openDonePage("denied");
    const link = await screen.findByRole("link", { name: "Continue in this window" });
    expect(link.getAttribute("href")).toBe("/onboarding/github?error=denied");
  });
});
