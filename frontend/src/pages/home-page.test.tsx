import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { fakeApi, meFor, PROJECT_PAYFLOW, rolesFor } from "@/test/fake-api";

afterEach(cleanup);

const MEMBER_PROJECT = { ...PROJECT_PAYFLOW, sharedProjectId: 8, githubRepoFullName: "acme/docs", myProjectMemberRole: "MEMBER",
  mySharedFolderPath: "docs" };

function openHome(me: ReturnType<typeof meFor>, extra: Record<string, { status: number; body?: unknown }> = {}) {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: me },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/projects": { status: 200, body: [PROJECT_PAYFLOW, MEMBER_PROJECT] },
    "GET /api/v1/members": { status: 200, body: [{ userAccountId: 1, displayName: "Dana Owner", email: null, githubLogin: null,
      role: "OWNER", customRoleId: null, roleName: "Owner", status: "ACTIVE", lastSignInAt: null, projectCount: 1, you: true },
    { userAccountId: 4, displayName: "Tess Teammate", email: null, githubLogin: null, role: "DEVELOPER", customRoleId: null,
      roleName: "Developer", status: "ACTIVE", lastSignInAt: null, projectCount: 0, you: false }] },
    "GET /api/v1/invites": { status: 200, body: [] },
    "GET /api/v1/roles": { status: 200, body: rolesFor() },
    ...extra,
  });
  render(<RouterProvider router={createMemoryRouter(routes, { initialEntries: ["/home"] })} />);
  return calls;
}

describe("Home and the account menu", () => {
  it("an owner alone sees the invite card; a developer never does and gets no invite or settings in the menu", async () => {
    openHome(meFor("DONE"), { "GET /api/v1/members": { status: 200, body: [{ userAccountId: 1 }] } });
    expect(await screen.findByRole("heading", { name: "Invite your team" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Account menu for Dana Owner" }));
    const menu = screen.getByRole("menu");
    expect(within(menu).getAllByRole("menuitem").map((item) => item.textContent?.trim()))
      .toEqual(["Invite people", "Members", "Roles", "Sign out"]);
    cleanup();

    const calls = openHome(meFor("DONE", { owner: false }));
    await screen.findByText("acme/docs");
    expect(screen.queryByRole("heading", { name: "Invite your team" })).toBeNull();
    expect(calls).not.toContain("GET /api/v1/members");
    fireEvent.click(screen.getByRole("button", { name: "Account menu for Dana Owner" }));
    expect(within(screen.getByRole("menu")).getAllByRole("menuitem").map((item) => item.textContent?.trim())).toEqual(["Sign out"]);
    // Only where they are the project owner (payflow), not where they are a member (docs).
    expect(screen.getAllByRole("button", { name: "Manage access" })).toHaveLength(1);
  });

  it("the invite card hides once the team has more people and nothing is pending", async () => {
    openHome(meFor("DONE"));
    await screen.findByText("acme/payflow");
    expect(screen.queryByRole("heading", { name: "Invite your team" })).toBeNull();
  });

  it("Manage access lists who has access, adds a teammate, explains a refused folder change and removes after confirming", async () => {
    const calls = openHome(meFor("DONE"), {
      "GET /api/v1/projects/7/members": { status: 200, body: [
        { projectMemberId: 1, userAccountId: 1, githubLogin: null, displayName: "Dana Owner", projectMemberRole: "OWNER", sharedFolderPath: null, createdAt: "" },
        { projectMemberId: 2, userAccountId: 5, githubLogin: "sdu1", displayName: null, projectMemberRole: "MEMBER", sharedFolderPath: "src", createdAt: "" }] },
      "POST /api/v1/projects/7/members": { status: 201, body: {} },
      "PUT /api/v1/projects/7/members/2": { status: 409, body: { status: 409, message: "They already have a workspace with the current access. Remove their access and add it again with the new folder (their workspace is deleted)." } },
      "DELETE /api/v1/projects/7/members/2": { status: 204 },
    });
    fireEvent.click((await screen.findAllByRole("button", { name: "Manage access" }))[0]!);
    const dialog = await screen.findByRole("dialog", { name: "Access to acme/payflow" });
    expect(await within(dialog).findByText("sdu1")).toBeTruthy();
    expect(within(dialog).getByText("owner")).toBeTruthy();

    fireEvent.change(within(dialog).getByLabelText("Teammate"), { target: { value: "4" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Add" }));
    await within(dialog).findByText("sdu1");

    fireEvent.change(await within(dialog).findByLabelText("Folder for sdu1"), { target: { value: "lib" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText(/Remove their access and add it again/)).toBeTruthy();

    fireEvent.click(within(dialog).getByRole("button", { name: "Remove" }));
    const confirm = await screen.findByRole("dialog", { name: "Remove sdu1 from this project?" });
    fireEvent.click(within(confirm).getByRole("button", { name: "Remove" }));
    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(calls).toEqual(expect.arrayContaining(["POST /api/v1/projects/7/members", "PUT /api/v1/projects/7/members/2",
      "DELETE /api/v1/projects/7/members/2"]));
  });
});
