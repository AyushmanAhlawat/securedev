import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { audiencesOf, levelsFor } from "@/lib/compose-options";
import type { ComposeOptions } from "@/api/messages";
import { bodyOf, fakeApi, meFor } from "@/test/fake-api";

afterEach(cleanup);

const NOW = new Date().toISOString();
const item = (itemId: number, title: string, extra: Record<string, unknown> = {}) => ({ itemId, kind: "MESSAGE", level: "INFO",
  title, body: null, link: null, projectId: null, messageId: 100 + itemId, sender: { userId: 9, name: "Ada Admin" },
  audience: "USERS", createdAt: NOW, read: false, copyLineLimit: null, watermark: null, ...extra });

/** A developer: INFO everywhere; the owner (rank above) only INFO with 2 left today; no company-wide messages. */
const DEVELOPER_OPTIONS: ComposeOptions = {
  companyLevels: [],
  projectLevels: ["INFO"],
  projects: Array.from({ length: 12 }, (_, index) => ({ projectId: index + 1, name: `project-number-${index + 1}`, levels: ["INFO"] })),
  recipients: [
    { userId: 9, name: "Ada Admin", role: "ADMIN", levels: ["INFO"], higherRank: true, remainingToday: 2 },
    { userId: 5, name: "Vi Ewer", role: "VIEWER", levels: ["INFO", "IMPORTANT"], higherRank: false, remainingToday: null },
  ],
};

function openInbox(extra: Record<string, unknown> = {}, path = "/inbox", options: ComposeOptions = DEVELOPER_OPTIONS) {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: meFor("DONE", { owner: false }) },
    "/api/v1/auth/csrf": { status: 204 },
    "/api/v1/messages/unread-counts": { status: 200, body: { all: 3, critical: 1, important: 0, info: 2 } },
    "GET /api/v1/messages/compose-options": { status: 200, body: options },
    "GET /api/v1/messages/mutes": { status: 200, body: { projectIds: [], senderIds: [] } },
    "GET /api/v1/messages/inbox?tab=ALL&size=10": { status: 200, body: { items: [item(1, "Hello")], nextCursor: null } },
    ...(extra as Record<string, { status: number; body?: unknown }>),
  });
  render(<RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />);
  return calls;
}

describe("compose options", () => {
  it("offers only the audiences and levels the server allows, per chosen people", () => {
    expect(audiencesOf(DEVELOPER_OPTIONS)).toEqual(["USERS", "PROJECT"]);
    expect(levelsFor(DEVELOPER_OPTIONS, "USERS", null, [5])).toEqual(["INFO", "IMPORTANT"]);
    expect(levelsFor(DEVELOPER_OPTIONS, "USERS", null, [5, 9])).toEqual(["INFO"]); // every chosen person must allow it
    expect(levelsFor(DEVELOPER_OPTIONS, "COMPANY", null, [])).toEqual([]);
    const owner: ComposeOptions = { ...DEVELOPER_OPTIONS, companyLevels: ["INFO", "IMPORTANT", "CRITICAL"] };
    expect(audiencesOf(owner)).toEqual(["USERS", "PROJECT", "COMPANY"]);
    expect(levelsFor(owner, "COMPANY", null, [])).toEqual(["INFO", "IMPORTANT", "CRITICAL"]);
    expect(levelsFor(owner, "PROJECT", 3, [])).toEqual(["INFO"]);
  });
});

describe("/inbox", () => {
  it("shows the tabs with unread badges; many channel tabs scroll in their strip instead of wrapping", async () => {
    openInbox();
    expect(await screen.findByText("Hello")).toBeTruthy();
    expect(within(screen.getByRole("tab", { name: /All/ })).getByText("3")).toBeTruthy();
    expect(within(screen.getByRole("tab", { name: /Critical/ })).getByText("1")).toBeTruthy();
    expect(within(screen.getByRole("tab", { name: /Important/ })).queryByText("0")).toBeNull();
    expect(await screen.findByRole("tab", { name: "# project-number-12" })).toBeTruthy();
    const strip = screen.getByTestId("tab-strip");
    expect(strip.className).toContain("overflow-x-auto");
    expect(strip.className).toContain("whitespace-nowrap");
    expect(screen.getAllByRole("tab").every((tab) => tab.className.includes("shrink-0"))).toBe(true);
  });

  it("loads more with the cursor, never showing an item twice, in a fixed-height panel", async () => {
    const calls = openInbox({
      "GET /api/v1/messages/inbox?tab=ALL&size=10": { status: 200, body: { items: [item(3, "Third"), item(2, "Second")], nextCursor: "2" } },
      "GET /api/v1/messages/inbox?tab=ALL&size=10&cursor=2": { status: 200, body: { items: [item(2, "Second"), item(1, "First")], nextCursor: null } },
    });
    expect(await screen.findByText("Third")).toBeTruthy();
    expect(screen.getByTestId("paginated-panel").style.maxHeight).toBe("28rem");
    fireEvent.click(screen.getByRole("button", { name: "Load more" }));
    expect(await screen.findByText("First")).toBeTruthy();
    expect(screen.getAllByText("Second")).toHaveLength(1);
    expect(calls).toContain("GET /api/v1/messages/inbox?tab=ALL&size=10&cursor=2");
    expect(screen.queryByRole("button", { name: "Load more" })).toBeNull();
  });

  it("marks an item read (the badge follows) and mutes its sender", async () => {
    const calls = openInbox({
      "POST /api/v1/messages/inbox/1/read": { status: 200, body: { all: 2, critical: 1, important: 0, info: 1 } },
      "PUT /api/v1/messages/mutes/sender/9": { status: 200, body: { projectIds: [], senderIds: [9] } },
    });
    fireEvent.click(await screen.findByRole("button", { name: "Mark read" }));
    await waitFor(() => expect(within(screen.getByRole("tab", { name: /All/ })).getByText("2")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Mute Ada Admin" }));
    await waitFor(() => expect(calls).toContain("PUT /api/v1/messages/mutes/sender/9"));
  });

  it("composes: a higher-ranked person allows INFO only and the limit is shown; the message goes out", async () => {
    const calls = openInbox({ "POST /api/v1/messages": { status: 201, body: {} } });
    fireEvent.click(await screen.findByRole("button", { name: "New message" }));
    const dialog = await screen.findByRole("dialog", { name: "New message" });
    expect(within(await within(dialog).findByLabelText("To")).getAllByRole("option").map((option) => option.textContent))
      .toEqual(["People", "A project's members"]);
    fireEvent.click(within(dialog).getByLabelText("Vi Ewer"));
    expect(within(within(dialog).getByLabelText("Level")).getAllByRole("option").map((option) => option.textContent))
      .toEqual(["Info", "Important"]);
    fireEvent.click(within(dialog).getByLabelText("Ada Admin"));
    expect(within(within(dialog).getByLabelText("Level")).getAllByRole("option").map((option) => option.textContent)).toEqual(["Info"]);
    expect(within(dialog).getByText("Ada Admin has a higher role: INFO only, 2 more today until they answer.")).toBeTruthy();
    fireEvent.change(within(dialog).getByLabelText("Subject"), { target: { value: "Standup" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Send" }));
    await waitFor(() => expect(calls).toContain("POST /api/v1/messages"));
    expect(bodyOf("POST", "/api/v1/messages")).toEqual({ level: "INFO", audience: "USERS", subject: "Standup", userIds: [5, 9] });
  });

  it("replies to the sender only", async () => {
    const calls = openInbox({ "POST /api/v1/messages": { status: 201, body: {} } });
    fireEvent.click(await screen.findByRole("button", { name: "Reply" }));
    const dialog = await screen.findByRole("dialog", { name: "Reply to Ada Admin" });
    expect(within(dialog).queryByLabelText("To")).toBeNull();
    fireEvent.change(await within(dialog).findByLabelText("Subject"), { target: { value: "Re: Hello" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Send" }));
    await waitFor(() => expect(calls).toContain("POST /api/v1/messages"));
    expect(bodyOf("POST", "/api/v1/messages")).toEqual({ level: "INFO", subject: "Re: Hello", replyToMessageId: 101 });
  });

  it("a message body is guarded: copies over the limit are stopped and the watermark is shown", async () => {
    openInbox({
      "GET /api/v1/messages/inbox?tab=ALL&size=10": { status: 200, body: { items: [item(1, "Plan", {
        body: "line 1\nline 2\nline 3", copyLineLimit: 2, watermark: true })], nextCursor: null } },
    });
    const text = await screen.findByText(/line 1/);
    expect(screen.getByTestId("watermark")).toBeTruthy();
    const selection = { toString: () => "line 1\nline 2\nline 3" } as Selection;
    const original = window.getSelection;
    window.getSelection = () => selection;
    const copy = new Event("copy", { bubbles: true, cancelable: true });
    text.dispatchEvent(copy);
    window.getSelection = original;
    expect(copy.defaultPrevented).toBe(true);
    expect(await screen.findByText("You can copy at most 2 lines at once here.")).toBeTruthy();
  });
});
