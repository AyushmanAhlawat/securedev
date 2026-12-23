import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, screen } from "@testing-library/react";
import { bodyOf, fakeApi, meFor } from "@/test/fake-api";
import { openPage } from "@/test/open-page";

afterEach(cleanup);

const COMPANY = { name: "Demo Company", slug: "demo-company-1", businessType: "SOFTWARE_AGENCY", country: "DE",
  timeZone: "Europe/Berlin", teamSize: "6-20", createdAt: new Date().toISOString() };

describe("/settings/company", () => {
  it("an owner edits the details; the short name is read-only and never sent", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE") },
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/company": { status: 200, body: COMPANY },
      "PUT /api/v1/company": { status: 200, body: { ...COMPANY, name: "Acme Labs" } },
    });
    openPage("/settings/company");
    const slug = await screen.findByLabelText("Short name (for sign-in)") as HTMLInputElement;
    expect(slug.readOnly).toBe(true);
    expect(slug.value).toBe("demo-company-1");
    fireEvent.change(screen.getByLabelText("Company or business name"), { target: { value: "  Acme Labs " } });
    fireEvent.click(screen.getByRole("button", { name: "Save details" }));
    expect(await screen.findByText("Details saved.")).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/company")).toEqual({ name: "Acme Labs", businessType: "SOFTWARE_AGENCY", country: "DE",
      timeZone: "Europe/Berlin", teamSize: "6-20" });
  });

  it("a developer is told they can't, and nothing is asked of the server", async () => {
    const calls = fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE", { owner: false }) },
      "/api/v1/auth/csrf": { status: 204 },
    });
    openPage("/settings/company");
    expect(await screen.findByText("Your role can't change the company's details.")).toBeTruthy();
    expect(calls).not.toContain("GET /api/v1/company");
  });
});
