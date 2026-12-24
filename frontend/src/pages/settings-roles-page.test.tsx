import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { bodyOf, fakeApi, meFor, rolesFor } from "@/test/fake-api";

afterEach(cleanup);

function openRoles(me: ReturnType<typeof meFor>) {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: me },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/roles": { status: 200, body: rolesFor() },
    "POST /api/v1/roles": { status: 201, body: {} },
    "DELETE /api/v1/roles/5": { status: 409, body: { status: 409, message: "Members or pending invites still use this role; give them another role first" } },
  });
  render(<RouterProvider router={createMemoryRouter(routes, { initialEntries: ["/settings/roles"] })} />);
  return calls;
}

describe("/settings/roles", () => {
  it("shows the built-in roles read-only and the custom ones with actions", async () => {
    openRoles(meFor("DONE"));
    expect(await screen.findByText("Owner")).toBeTruthy();
    expect(screen.getByText("Plus what only owners do: manage owners.")).toBeTruthy();
    expect(screen.getByText("No permissions: can view the projects they are added to.")).toBeTruthy(); // Viewer
    expect(screen.getAllByRole("button", { name: "Edit" })).toHaveLength(1); // only the custom role
  });

  it("creates a role only from permissions the editor holds", async () => {
    const me = { ...meFor("DONE", { owner: false }), permissions: ["roles.manage", "members.invite"] };
    openRoles(me);
    fireEvent.click(await screen.findByRole("button", { name: "New custom role" }));
    fireEvent.change(screen.getByLabelText("Role name"), { target: { value: "Recruiter 2" } });
    const github = screen.getByRole("checkbox", { name: /github\.manage/ }) as HTMLInputElement;
    expect(github.disabled).toBe(true);
    fireEvent.click(screen.getByRole("checkbox", { name: /members\.invite/ }));
    // Feature M: a rank for the anti-spam rules, DEVELOPER unless chosen; never the owner's.
    const rank = screen.getByLabelText("Rank") as HTMLSelectElement;
    expect(rank.value).toBe("DEVELOPER");
    expect([...rank.options].map((option) => option.value)).toEqual(["ADMIN", "DEVELOPER", "VIEWER"]);
    fireEvent.change(rank, { target: { value: "VIEWER" } });
    fireEvent.click(screen.getByRole("button", { name: "Save role" }));
    await screen.findByRole("button", { name: "New custom role" });
    expect(bodyOf("POST", "/api/v1/roles")).toEqual({ name: "Recruiter 2", permissions: ["members.invite"], rank: "VIEWER" });
  });

  it("explains why a role in use cannot be deleted", async () => {
    openRoles(meFor("DONE"));
    fireEvent.click(await screen.findByRole("button", { name: "Delete" }));
    const dialog = await screen.findByRole("dialog", { name: "Delete Recruiter?" });
    fireEvent.click(within(dialog).getByRole("button", { name: "Delete" }));
    expect(await within(dialog).findByText(/still use this role/)).toBeTruthy();
  });

  it("someone who can see roles but not manage them gets no actions", async () => {
    openRoles({ ...meFor("DONE", { owner: false }), permissions: ["members.invite"] });
    expect(await screen.findByText("Owner")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "New custom role" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Edit" })).toBeNull();
  });
});
