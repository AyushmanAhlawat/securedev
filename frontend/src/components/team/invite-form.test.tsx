import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { InviteForm } from "@/components/team/invite-form";
import { bodyOf, fakeApi, PROJECT_PAYFLOW, rolesFor } from "@/test/fake-api";
import type { Project } from "@/api/projects";
import type { Role } from "@/api/roles";

afterEach(cleanup);

function renderForm({ ownerView = true, defaultProjectId }: { ownerView?: boolean; defaultProjectId?: number } = {}) {
  const onSent = vi.fn();
  render(<InviteForm roles={rolesFor({ ownerView }).roles as Role[]} projects={[PROJECT_PAYFLOW as Project]}
                     defaultProjectId={defaultProjectId} onSent={onSent} />);
  return onSent;
}

describe("the invite form", () => {
  it("offers only the roles the inviter may give", () => {
    fakeApi({});
    renderForm({ ownerView: false });
    const options = within(screen.getByLabelText("Role 1")).getAllByRole("option").map((option) => option.textContent);
    expect(options).toEqual(["Choose a role", "Developer", "Viewer", "Recruiter"]);
  });

  it("asks for an email and a role, and a folder for folder shares", () => {
    fakeApi({});
    renderForm();
    fireEvent.click(screen.getByRole("button", { name: "Send invite" }));
    expect(screen.getByText("Each person needs an email and a role.")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Email 1"), { target: { value: "dana@example.com" } });
    fireEvent.change(screen.getByLabelText("Role 1"), { target: { value: "DEVELOPER" } });
    fireEvent.click(screen.getByRole("button", { name: /Add a project/ }));
    fireEvent.change(screen.getByLabelText("Projects 1.1"), { target: { value: "7" } });
    fireEvent.change(screen.getByLabelText("Folder 1.1"), { target: { value: "FOLDER" } });
    fireEvent.click(screen.getByRole("button", { name: "Send invite" }));
    expect(screen.getByText("Enter the folder for each folder share.")).toBeTruthy();
  });

  it("sends one invite per person with role and project access, keeps failed rows and reports what was sent", async () => {
    fakeApi({
      "/api/v1/auth/csrf": { status: 204 },
      "POST /api/v1/invites": () => {
        const body = bodyOf("POST", "/api/v1/invites");
        return body?.email === "taken@example.com"
          ? { status: 409, body: { status: 409, message: "This person is already a member of your company" } }
          : { status: 201, body: { inviteId: 1, email: body?.email, status: "PENDING" } };
      },
    });
    const onSent = renderForm({ defaultProjectId: 7 });
    fireEvent.change(screen.getByLabelText("Email 1"), { target: { value: " Dana@example.com " } });
    fireEvent.change(screen.getByLabelText("Role 1"), { target: { value: "CUSTOM:5" } });
    fireEvent.change(screen.getByLabelText("Folder 1.1"), { target: { value: "FOLDER" } });
    fireEvent.change(screen.getByLabelText("Folder path 1.1"), { target: { value: "src" } });
    fireEvent.click(screen.getByRole("button", { name: /Add another person/ }));
    fireEvent.change(screen.getByLabelText("Email 2"), { target: { value: "taken@example.com" } });
    fireEvent.change(screen.getByLabelText("Role 2"), { target: { value: "VIEWER" } });
    fireEvent.click(screen.getByRole("button", { name: "Send 2 invites" }));

    expect(await screen.findByText("Invite sent.")).toBeTruthy();
    expect(screen.getByText("This person is already a member of your company")).toBeTruthy();
    expect((screen.getByLabelText("Email 1") as HTMLInputElement).value).toBe("taken@example.com"); // only the failed row stays
    expect(onSent).toHaveBeenCalledTimes(1);
    const calls = (fetch as unknown as { mock: { calls: [string, RequestInit?][] } }).mock.calls
      .filter(([path, init]) => path === "/api/v1/invites" && init?.method === "POST")
      .map(([, init]) => JSON.parse(String(init!.body)));
    expect(calls[0]).toEqual({ email: "Dana@example.com", role: "CUSTOM", customRoleId: 5,
      projects: [{ projectId: 7, access: "FOLDER", folder: "src" }] });
  });
});
