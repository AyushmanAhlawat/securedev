import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { fakeApi, meFor } from "@/test/fake-api";
import type { OnboardingStep } from "@/api/session";
import type { ConnectStatus, InstallationChoice } from "@/api/onboarding";
import { connectMessage } from "@/lib/github-popup";

afterEach(cleanup);

const INSTALL_URL = "https://github.com/apps/securedev/installations/new";
const AUTHORIZE_URL = "https://github.com/login/oauth/authorize?client_id=Iv1&state=s";

function connect(status: ConnectStatus["status"], installations: InstallationChoice[] = []): ConnectStatus {
  return { status, expiresAt: null, githubLogin: status === "READY" ? "secureDevUser1" : null, installUrl: INSTALL_URL,
    installations };
}

function installation(id: number, accountLogin: string, reason: InstallationChoice["reason"] = null): InstallationChoice {
  return { installationId: id, accountLogin, accountType: "User", repositorySelection: "selected", linkable: reason === null,
    reason };
}

/** Stands in for the GitHub window: records where it was sent. */
function fakeGithubWindow() {
  const visited: string[] = [];
  const popup = { closed: false, close: vi.fn(), focus: vi.fn(),
    location: { set href(value: string) { visited.push(value); } } } as unknown as Window;
  vi.spyOn(window, "open").mockReturnValue(popup);
  return { popup, visited };
}

/** A window message as the browser delivers it (origin and source are set by the browser, not the sender). */
function send(data: unknown, source: unknown, origin = window.location.origin) {
  const event = new Event("message");
  Object.defineProperties(event, { data: { value: data }, origin: { value: origin }, source: { value: source } });
  window.dispatchEvent(event);
}

function openAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<RouterProvider router={router} />);
  return router;
}

describe("Connect GitHub", () => {
  it("approve on GitHub, then the page lists what you can connect and links the one you pick", async () => {
    let step: OnboardingStep = "CONNECT_GITHUB";
    let server = connect("NONE");
    const calls = fakeApi({
      "/api/v1/me": () => ({ status: 200, body: meFor(step) }),
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/onboarding/github/connect": () => ({ status: 200, body: server }),
      "POST /api/v1/onboarding/github/connect": () => {
        server = connect("AUTHORIZING");
        return { status: 200, body: { authorizeUrl: AUTHORIZE_URL } };
      },
      "POST /api/v1/onboarding/github/connect/installations/11": () => {
        step = "CHOOSE_REPOSITORIES";
        return { status: 204 };
      },
      "GET /api/v1/onboarding/repositories": { status: 200, body: [] },
    });
    const { popup, visited } = fakeGithubWindow();
    const router = openAt("/onboarding/github");

    (await screen.findByRole("button", { name: "Connect GitHub" })).click();
    await screen.findByText("Waiting for GitHub… Approve SecureDev in the GitHub window.");
    expect(screen.getByText(/shows 404, the App isn't public yet/)).toBeTruthy();
    expect(visited).toEqual([AUTHORIZE_URL]);
    expect(router.state.location.pathname).toBe("/onboarding/github"); // this window stays put

    // GitHub approved: the next check shows the installations (no redirect needed).
    server = connect("READY", [installation(11, "secureDevUser1"),
      installation(12, "AyushmanAhlawat", "LINKED_ELSEWHERE")]);
    (await screen.findByRole("button", { name: "Reopen GitHub window" })).click();
    send(connectMessage("installed"), popup); // e.g. after an install: check at once
    await screen.findByText("secureDevUser1");
    expect(screen.getByText(/GitHub account: secureDevUser1/)).toBeTruthy();
    const buttons = screen.getAllByRole("button", { name: "Use this one" }) as HTMLButtonElement[];
    expect(buttons.map((button) => button.disabled)).toEqual([false, true]);
    // Long names break and badges wrap instead of overlapping the name.
    const name = screen.getByText("secureDevUser1", { selector: "span.font-semibold" });
    expect(name.className).toContain("[overflow-wrap:anywhere]");
    expect(screen.getAllByText("personal account")[0]!.parentElement!.className).toContain("flex-wrap");
    expect(screen.getByText("already used by another SecureDev company")).toBeTruthy();

    (screen.getByRole("button", { name: "Install on another account" })).click();
    expect(visited.at(-1)).toBe(INSTALL_URL);

    buttons[0]!.click();
    await screen.findByRole("heading", { level: 1, name: "Choose repositories" });
    expect(calls).toContain("POST /api/v1/onboarding/github/connect/installations/11");
    expect(calls).not.toContain("POST /api/v1/onboarding/github/connect/installations/12");
    expect(popup.close).toHaveBeenCalled();
  });

  it("messages from another origin or another window are ignored", async () => {
    let checks = 0;
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB") },
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/onboarding/github/connect": () => { checks++; return { status: 200, body: connect("NONE") }; },
      "POST /api/v1/onboarding/github/connect": { status: 200, body: { authorizeUrl: AUTHORIZE_URL } },
    });
    const { popup } = fakeGithubWindow();
    openAt("/onboarding/github");
    await screen.findByRole("button", { name: "Connect GitHub" });
    const before = checks;
    send(connectMessage("denied"), popup, "https://evil.example");
    send(connectMessage("denied"), window);
    send({ source: "securedev-github-connect", result: "denied", token: "x" }, {} as Window);
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(checks).toBe(before);
    expect(screen.queryByText("SecureDev was not approved on GitHub, so nothing was connected.")).toBeNull();
  });

  it("a refusal from the GitHub window is explained", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB") },
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/onboarding/github/connect": { status: 200, body: connect("NONE") },
      "POST /api/v1/onboarding/github/connect": { status: 200, body: { authorizeUrl: AUTHORIZE_URL } },
    });
    const { popup } = fakeGithubWindow();
    openAt("/onboarding/github");
    (await screen.findByRole("button", { name: "Connect GitHub" })).click();
    await new Promise((resolve) => setTimeout(resolve, 20));
    send(connectMessage("denied"), popup);
    expect(await screen.findByText("SecureDev was not approved on GitHub, so nothing was connected.")).toBeTruthy();
  });

  it("after 15 minutes it says so and offers to connect again", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB") },
      "GET /api/v1/onboarding/github/connect": { status: 200, body: connect("EXPIRED") },
    });
    openAt("/onboarding/github");
    expect(await screen.findByText(/took longer than 15 minutes/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "Connect GitHub again" })).toBeTruthy();
  });

  it("an empty list explains what to do and keeps the way forward", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB") },
      "GET /api/v1/onboarding/github/connect": { status: 200, body: connect("READY") },
    });
    openAt("/onboarding/github");
    expect(await screen.findByText(/not installed on an account you own yet/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "Install on another account" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Check again" })).toBeTruthy();
    expect(screen.getByText(/Asked an organization owner/)).toBeTruthy();
  });

  it("a blocked window can continue in this tab", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB") },
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/onboarding/github/connect": { status: 200, body: connect("NONE") },
      "POST /api/v1/onboarding/github/connect": { status: 200, body: { authorizeUrl: AUTHORIZE_URL } },
    });
    vi.spyOn(window, "open").mockReturnValue(null);
    const assign = vi.fn();
    vi.stubGlobal("location", { ...window.location, assign, origin: window.location.origin });
    openAt("/onboarding/github");
    (await screen.findByRole("button", { name: "Connect GitHub" })).click();
    (await screen.findByRole("button", { name: "Continue in this tab" })).click();
    await vi.waitFor(() => expect(assign).toHaveBeenCalledWith(AUTHORIZE_URL));
    vi.unstubAllGlobals();
  });

  it("members never reach Connect GitHub", async () => {
    fakeApi({ "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB", { owner: false }) } });
    const router = openAt("/onboarding/github");
    await screen.findByRole("heading", { level: 1, name: "Your company is still being set up" });
    expect(router.state.location.pathname).toBe("/onboarding/pending");
  });
});
