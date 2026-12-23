import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { fakeApi, homeFor, meFor, PROJECT_PAYFLOW, rolesFor } from "@/test/fake-api";
import type { OnboardingStep } from "@/api/session";

afterEach(cleanup);

describe("onboarding: invite your team", () => {
  it("sends invites, lists them, then continues to Home", async () => {
    let step: OnboardingStep = "INVITE_TEAM";
    fakeApi({
      "/api/v1/me": () => ({ status: 200, body: meFor(step) }),
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/roles": { status: 200, body: rolesFor() },
      "GET /api/v1/projects": { status: 200, body: [PROJECT_PAYFLOW] },
      "POST /api/v1/invites": () => {
        step = "DONE";
        return { status: 201, body: { inviteId: 3, email: "dev@example.com", role: "DEVELOPER", customRoleId: null, roleName: "Developer",
          status: "PENDING", forExistingAccount: false, projects: [], invitedByName: "Dana Owner", createdAt: "", expiresAt: "2026-12-30T00:00:00Z",
          lastSentAt: "", acceptedAt: null } };
      },
      "GET /api/v1/members": { status: 200, body: [{}, {}] },
      "GET /api/v1/invites": { status: 200, body: [] },
      "/api/v1/home": { status: 200, body: homeFor() },
    });
    const router = createMemoryRouter(routes, { initialEntries: ["/onboarding/invite"] });
    render(<RouterProvider router={router} />);
    fireEvent.change(await screen.findByLabelText("Email 1"), { target: { value: "dev@example.com" } });
    fireEvent.change(screen.getByLabelText("Role 1"), { target: { value: "DEVELOPER" } });
    fireEvent.click(screen.getByRole("button", { name: "Send invite" }));
    expect(await screen.findByRole("heading", { name: "Sent invites" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Do this later" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Continue to Home" }));
    await screen.findByText("acme/payflow");
    expect(router.state.location.pathname).toBe("/home");
  });

  it("'Do this later' is remembered by the server and opens Home", async () => {
    let step: OnboardingStep = "INVITE_TEAM";
    fakeApi({
      "/api/v1/me": () => ({ status: 200, body: meFor(step) }),
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/roles": { status: 200, body: rolesFor() },
      "GET /api/v1/projects": { status: 200, body: [PROJECT_PAYFLOW] },
      "POST /api/v1/onboarding/invite/skip": () => { step = "DONE"; return { status: 204 }; },
      "GET /api/v1/members": { status: 200, body: [{}, {}] },
      "GET /api/v1/invites": { status: 200, body: [] },
      "/api/v1/home": { status: 200, body: homeFor() },
    });
    const router = createMemoryRouter(routes, { initialEntries: ["/onboarding/invite"] });
    render(<RouterProvider router={router} />);
    fireEvent.click(await screen.findByRole("button", { name: "Do this later" }));
    await screen.findByText("acme/payflow");
    expect(router.state.location.pathname).toBe("/home");
  });
});
