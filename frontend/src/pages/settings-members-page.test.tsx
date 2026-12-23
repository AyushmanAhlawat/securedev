import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { bodyOf, fakeApi, meFor, rolesFor } from "@/test/fake-api";

afterEach(cleanup);

const MEMBERS = [
  { userAccountId: 1, displayName: "Dana Owner", email: "dana@example.com", githubLogin: null, role: "OWNER", customRoleId: null,
    roleName: "Owner", status: "ACTIVE", lastSignInAt: "2026-12-20T10:00:00Z", projectCount: 2, you: true },
  { userAccountId: 2, displayName: "Dev Eloper", email: "dev@example.com", githubLogin: null, role: "DEVELOPER", customRoleId: null,
    roleName: "Developer", status: "ACTIVE", lastSignInAt: null, projectCount: 1, you: false },
  { userAccountId: 3, displayName: null, email: null, githubLogin: "secureDevUser1", role: "DEVELOPER", customRoleId: null,
    roleName: "Developer", status: "INVITED", lastSignInAt: null, projectCount: 1, you: false },
];
const INVITES = [{ inviteId: 9, email: "new@example.com", role: "VIEWER", customRoleId: null, roleName: "Viewer", status: "PENDING",
  forExistingAccount: false, projects: [{ projectId: 7, projectName: "acme/payflow", folder: "src" }], invitedByName: "Dana Owner",
  createdAt: "2026-12-20T10:00:00Z", expiresAt: "2026-12-27T10:00:00Z", lastSentAt: "2026-12-20T10:00:00Z", acceptedAt: null }];

function openMembers(me: ReturnType<typeof meFor>) {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: me },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/members": { status: 200, body: MEMBERS },
    "GET /api/v1/roles": { status: 200, body: rolesFor() },
    "GET /api/v1/invites": { status: 200, body: INVITES },
    "PUT /api/v1/members/2/role": { status: 200, body: { ...MEMBERS[1], role: "VIEWER", roleName: "Viewer" } },
    "DELETE /api/v1/members/2": { status: 204 },
    "POST /api/v1/invites/9/resend": { status: 200, body: INVITES[0] },
    "DELETE /api/v1/invites/9": { status: 204 },
    "POST /api/v1/invites": { status: 201, body: INVITES[0] },
  });
  render(<RouterProvider router={createMemoryRouter(routes, { initialEntries: ["/settings/members"] })} />);
  return calls;
}

describe("/settings/members", () => {
  it("an owner changes a role, removes a member after confirming, and resends or withdraws invites", async () => {
    const calls = openMembers(meFor("DONE"));
    expect(await screen.findByText("Dev Eloper")).toBeTruthy();
    expect(screen.getAllByRole("button", { name: "Remove" })).toHaveLength(2); // everyone except yourself
    expect(screen.queryByLabelText("Role of Dana Owner")).toBeNull(); // your own role is read-only
    fireEvent.change(screen.getByLabelText("Role of Dev Eloper"), { target: { value: "VIEWER" } });
    expect(await screen.findByText("Role changed.")).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/members/2/role")).toEqual({ role: "VIEWER", customRoleId: null });

    fireEvent.click((await screen.findAllByRole("button", { name: "Remove" }))[0]!);
    const dialog = await screen.findByRole("dialog", { name: "Remove Dev Eloper?" });
    fireEvent.click(within(dialog).getByRole("button", { name: "Remove" }));
    await screen.findByText("Dev Eloper");
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(calls).toContain("DELETE /api/v1/members/2");

    fireEvent.click(await screen.findByRole("button", { name: "Resend" }));
    await waitFor(() => expect(calls).toContain("POST /api/v1/invites/9/resend"));
    await waitFor(() => expect(screen.queryByText("Loading members…")).toBeNull());
    fireEvent.click(await screen.findByRole("button", { name: "Withdraw" }));
    fireEvent.click(within(await screen.findByRole("dialog", { name: "Withdraw this invite?" })).getByRole("button", { name: "Withdraw" }));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(calls).toEqual(expect.arrayContaining(["POST /api/v1/invites/9/resend", "DELETE /api/v1/invites/9"]));
  });

  it("an account from before company sign-in gets an invite that keeps its projects", async () => {
    openMembers(meFor("DONE"));
    fireEvent.click(await screen.findByRole("button", { name: "Send invite" }));
    const dialog = await screen.findByRole("dialog", { name: "Send secureDevUser1 an invite" });
    fireEvent.change(within(dialog).getByLabelText("Their email"), { target: { value: "sdu1@example.com" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Send invite" }));
    expect(await screen.findByText("Invite sent.")).toBeTruthy();
    expect(bodyOf("POST", "/api/v1/invites")).toEqual({ email: "sdu1@example.com", role: "DEVELOPER", customRoleId: null,
      userAccountId: 3, projects: [] });
  });

  it("someone who may only invite sees roles as text and no remove buttons", async () => {
    const me = { ...meFor("DONE", { owner: false }), permissions: ["members.invite"] };
    openMembers(me);
    expect(await screen.findByText("Dev Eloper")).toBeTruthy();
    expect(screen.queryByLabelText("Role of Dev Eloper")).toBeNull();
    expect(screen.queryByRole("button", { name: "Remove" })).toBeNull();
    expect(screen.getByRole("button", { name: "Invite people" })).toBeTruthy();
  });

  it("a developer is told the page is not for their role", async () => {
    const calls = openMembers(meFor("DONE", { owner: false }));
    expect(await screen.findByText("Your role does not allow managing members.")).toBeTruthy();
    expect(calls).not.toContain("GET /api/v1/members");
  });
});
