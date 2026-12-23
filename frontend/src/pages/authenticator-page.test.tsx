import { StrictMode } from "react";
import { afterEach, describe, expect, it } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { fakeApi } from "@/test/fake-api";

afterEach(cleanup);

const ENROLMENT = { status: 200, body: { otpauthUri: "otpauth://totp/SecureDev:acme:dev@example.com?secret=JBSWY3DPEHPK3PXP&issuer=SecureDev" } };

function openAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<StrictMode><RouterProvider router={router} /></StrictMode>);
  return router;
}

describe("the authenticator page", () => {
  it("asks for the setup key once, even when StrictMode runs effects twice", async () => {
    const calls = fakeApi({ "/api/v1/auth/csrf": { status: 204 }, "POST /api/v1/auth/totp/enrol": ENROLMENT });
    openAt("/invite/authenticator");
    expect(await screen.findByLabelText("Code from the app")).toBeTruthy();
    expect(calls.filter((call) => call === "POST /api/v1/auth/totp/enrol")).toHaveLength(1);
  });

  it.each([
    ["/signup/authenticator", "Step 4 of 4"],
    ["/invite/authenticator", "Step 2 of 2"],
  ])("%s shows %s", async (path, step) => {
    fakeApi({ "/api/v1/auth/csrf": { status: 204 }, "POST /api/v1/auth/totp/enrol": ENROLMENT });
    openAt(path);
    await screen.findByLabelText("Code from the app");
    expect(screen.getByText(step)).toBeTruthy();
  });

  it("signing in without an authenticator shows no sign-up steps", async () => {
    fakeApi({ "/api/v1/auth/csrf": { status: 204 }, "POST /api/v1/auth/totp/enrol": ENROLMENT });
    openAt("/login/authenticator");
    await screen.findByLabelText("Code from the app");
    expect(screen.queryByText(/Step \d of \d/)).toBeNull();
  });
});
