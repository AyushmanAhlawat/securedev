import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { bodyOf, fakeApi } from "@/test/fake-api";

afterEach(cleanup);

const LOOKUP = { companyName: "Demo Company 1", companySlug: "demo-company-1", invitedByName: "Dana Owner",
  roleName: "Developer", email: "dev@example.com", forExistingAccount: false };

function openAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<RouterProvider router={router} />);
  return router;
}

describe("/invite/accept", () => {
  it("shows who invited whom, then sets the name and password and continues to the authenticator", async () => {
    const calls = fakeApi({
      "/api/v1/auth/csrf": { status: 204 },
      "POST /api/v1/invites/lookup": { status: 200, body: LOOKUP },
      "POST /api/v1/invites/accept": { status: 200, body: { companyName: "Demo Company 1", companySlug: "demo-company-1" } },
      "POST /api/v1/auth/totp/enrol": { status: 200, body: { otpauthUri: "otpauth://totp/SecureDev:demo-company-1:dev@example.com?secret=JBSWY3DPEHPK3PXP&issuer=SecureDev" } },
    });
    const router = openAt("/invite/accept?token=tok-123");
    expect(await screen.findByRole("heading", { name: "Join Demo Company 1" })).toBeTruthy();
    expect(screen.getByText("Dana Owner invited you as Developer.")).toBeTruthy();
    expect((screen.getByLabelText("Email") as HTMLInputElement).value).toBe("dev@example.com");
    expect(bodyOf("POST", "/api/v1/invites/lookup")).toEqual({ token: "tok-123" }); // in the body, not a URL

    fireEvent.change(screen.getByLabelText("Your name"), { target: { value: "Dev Eloper" } });
    fireEvent.change(screen.getByLabelText("Choose a password"), { target: { value: "a long and unusual passphrase" } });
    fireEvent.click(screen.getByRole("button", { name: "Accept and continue" }));
    expect(await screen.findByRole("heading", { name: "Set up your authenticator" })).toBeTruthy();
    expect(router.state.location.pathname).toBe("/invite/authenticator");
    expect(screen.getByText(/Step 2 of 2/)).toBeTruthy();
    expect(bodyOf("POST", "/api/v1/invites/accept")).toEqual({ token: "tok-123", name: "Dev Eloper",
      password: "a long and unusual passphrase" });
    expect(calls.every((call) => !call.includes("tok-123"))).toBe(true);
  });

  it.each([
    [410, "This invite expired. Ask the person who invited you for a new one."],
    [410, "This invite was already used. Sign in instead."],
    [410, "This invite was withdrawn. Ask the person who invited you."],
    [404, "This invite link is not valid. Check that you copied the whole link."],
  ])("a %s answer shows its clear message", async (status, message) => {
    fakeApi({ "/api/v1/auth/csrf": { status: 204 }, "POST /api/v1/invites/lookup": { status, body: { status, message } } });
    openAt("/invite/accept?token=old");
    expect(await screen.findByText(message)).toBeTruthy();
    expect(screen.getByRole("link", { name: "Go to sign-in" })).toBeTruthy();
  });

  it("a link without its token says so and asks nothing of the server", async () => {
    const calls = fakeApi({});
    openAt("/invite/accept");
    expect(await screen.findByText("This invite link is incomplete. Open the link from your email again.")).toBeTruthy();
    expect(calls).toEqual([]);
  });
});
