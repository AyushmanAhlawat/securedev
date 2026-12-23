import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { bodyOf, fakeApi, meFor } from "@/test/fake-api";
import { openPage } from "@/test/open-page";

afterEach(cleanup);

const PROFILE = { displayName: "Dev Eloper", email: "dev@example.com", githubLogin: null, authenticatorConfirmed: true, recoveryCodesLeft: 7 };
const SESSIONS = [
  { sessionId: "s-here", signInMethod: "PASSWORD", userAgent: "Firefox on Mac", createdAt: new Date().toISOString(), lastSeenAt: null, current: true },
  { sessionId: "s-phone", signInMethod: "PASSWORD", userAgent: "Safari on iPhone", createdAt: new Date().toISOString(), lastSeenAt: null, current: false },
];

function openProfile(extra: Record<string, unknown> = {}, profile: unknown = PROFILE) {
  return fakeApi({
    "/api/v1/me": { status: 200, body: meFor("DONE", { owner: false }) },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/me/profile": { status: 200, body: profile },
    "GET /api/v1/me/sessions": { status: 200, body: SESSIONS },
    ...(extra as Record<string, { status: number; body?: unknown }>),
  });
}

describe("/settings/profile", () => {
  it("every member gets it; a developer sees only the Profile tab", async () => {
    openProfile();
    openPage("/settings/profile");
    expect(await screen.findByRole("heading", { name: "Profile" })).toBeTruthy();
    const nav = screen.getByRole("navigation", { name: "Settings" });
    expect(within(nav).getAllByRole("link").map((link) => link.textContent)).toEqual(["Profile"]);
    expect(await screen.findByText(/7 recovery codes left/)).toBeTruthy();
  });

  it("saves the name and changes the password, saying how many sessions were signed out", async () => {
    const calls = openProfile({
      "PUT /api/v1/me/profile": { status: 200, body: { ...PROFILE, displayName: "Dana Dev" } },
      "POST /api/v1/me/password": { status: 200, body: { endedSessions: 1 } },
    });
    openPage("/settings/profile");
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "Dana Dev" } });
    fireEvent.click(screen.getByRole("button", { name: "Save name" }));
    expect(await screen.findByText("Name saved.")).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/me/profile")).toEqual({ displayName: "Dana Dev" });

    fireEvent.change(screen.getByLabelText("Current password"), { target: { value: "old passphrase here" } });
    fireEvent.change(screen.getByLabelText("New password"), { target: { value: "a brand new passphrase" } });
    fireEvent.click(screen.getByRole("button", { name: "Change password" }));
    expect(await screen.findByText("Password changed. 1 other session was signed out.")).toBeTruthy();
    expect((screen.getByLabelText("Current password") as HTMLInputElement).value).toBe("");
    expect(calls).toContain("POST /api/v1/me/password");
  });

  it("shows the server's refusal of a wrong current password", async () => {
    openProfile({ "POST /api/v1/me/password": { status: 400, body: { status: 400, message: "Your current password is not correct" } } });
    openPage("/settings/profile");
    fireEvent.change(await screen.findByLabelText("Current password"), { target: { value: "wrong" } });
    fireEvent.change(screen.getByLabelText("New password"), { target: { value: "a brand new passphrase" } });
    fireEvent.click(screen.getByRole("button", { name: "Change password" }));
    expect(await screen.findByText("Your current password is not correct")).toBeTruthy();
  });

  it("lists sessions, signs out another one after confirming, and all others", async () => {
    const calls = openProfile({
      "DELETE /api/v1/me/sessions/s-phone": { status: 204 },
      "POST /api/v1/me/sessions/end-others": { status: 200, body: { endedSessions: 1 } },
    });
    openPage("/settings/profile");
    expect(await screen.findByText("Safari on iPhone")).toBeTruthy();
    expect(screen.getByText("This browser")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Sign out" }));
    const confirm = await screen.findByRole("dialog", { name: "Sign out this session?" });
    fireEvent.click(within(confirm).getByRole("button", { name: "Sign out" }));
    await waitFor(() => expect(calls).toContain("DELETE /api/v1/me/sessions/s-phone"));
    fireEvent.click(await screen.findByRole("button", { name: "Sign out other sessions" }));
    expect(await screen.findByText("1 session signed out.")).toBeTruthy();
  });

  it("new recovery codes need a 6-digit code and are shown once", async () => {
    const codes = Array.from({ length: 10 }, (_, index) => `code-${index}`);
    openProfile({ "POST /api/v1/me/recovery-codes": { status: 200, body: { recoveryCodes: codes } } });
    openPage("/settings/profile");
    const button = await screen.findByRole("button", { name: "Get new recovery codes" });
    expect((button as HTMLButtonElement).disabled).toBe(true);
    fireEvent.change(screen.getByLabelText("Authenticator code"), { target: { value: "12a3456" } });
    expect((screen.getByLabelText("Authenticator code") as HTMLInputElement).value).toBe("123456");
    fireEvent.click(button);
    const dialog = await screen.findByRole("dialog", { name: "Your new recovery codes" });
    expect(within(dialog).getAllByRole("listitem")).toHaveLength(10);
    expect(bodyOf("POST", "/api/v1/me/recovery-codes")).toEqual({ code: "123456" });
    fireEvent.click(within(dialog).getByRole("button", { name: "I've saved them" }));
    await waitFor(() => expect(screen.queryByText("code-0")).toBeNull());
  });

  it("an account without an authenticator is told so and gets no code form", async () => {
    openProfile({}, { ...PROFILE, authenticatorConfirmed: false, recoveryCodesLeft: 0 });
    openPage("/settings/profile");
    expect(await screen.findByText("No authenticator app is set up for this account yet.")).toBeTruthy();
    expect(screen.queryByLabelText("Authenticator code")).toBeNull();
  });

  it("GitHub's answer comes back as a result code only and is explained", async () => {
    openProfile();
    openPage("/settings/profile?github=taken");
    expect(await screen.findByText("Someone else in your company already linked that GitHub account.")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Link GitHub account" })).toBeTruthy();
    cleanup();
    openProfile({}, { ...PROFILE, githubLogin: "dev-on-github" });
    openPage("/settings/profile?github=linked");
    expect(await screen.findByText("Linked to GitHub as dev-on-github.")).toBeTruthy();
    expect(screen.getByText("Your GitHub account is linked.")).toBeTruthy();
  });

  it("unlinking GitHub asks for a current authenticator code", async () => {
    const calls = openProfile({
      "POST /api/v1/me/github-unlink": { status: 204 },
    }, { ...PROFILE, githubLogin: "dev-on-github" });
    openPage("/settings/profile");
    fireEvent.click(await screen.findByRole("button", { name: "Unlink" }));
    const dialog = await screen.findByRole("dialog", { name: "Unlink your GitHub account?" });
    const confirm = within(dialog).getByRole("button", { name: "Unlink" }) as HTMLButtonElement;
    expect(confirm.disabled).toBe(true);
    fireEvent.change(within(dialog).getByLabelText("Authenticator code"), { target: { value: "654321" } });
    fireEvent.click(confirm);
    expect(await screen.findByText("Your GitHub account was unlinked.")).toBeTruthy();
    expect(bodyOf("POST", "/api/v1/me/github-unlink")).toEqual({ code: "654321" });
    expect(calls.filter((call) => call === "GET /api/v1/me/profile").length).toBeGreaterThan(1);
  });

  it("no Unlink without an authenticator (the server would refuse)", async () => {
    openProfile({}, { ...PROFILE, githubLogin: "dev-on-github", authenticatorConfirmed: false });
    openPage("/settings/profile");
    expect(await screen.findByText("Linked to GitHub as dev-on-github.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Unlink" })).toBeNull();
  });
});
