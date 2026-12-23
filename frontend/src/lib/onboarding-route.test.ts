import { describe, expect, it } from "vitest";
import { redirectFor } from "@/lib/onboarding-route";
import { meFor } from "@/test/fake-api";

const APP_PATHS = ["/home", "/workspace/1", "/onboarding/github", "/onboarding/repositories", "/onboarding/invite",
  "/onboarding/pending", "/onboarding/anything"];

function landing(me: ReturnType<typeof meFor>, path: string) {
  return redirectFor(me, path) ?? path;
}

describe("the onboarding gate rule", () => {
  it.each([
    ["CONNECT_GITHUB", "/onboarding/github"],
    ["CHOOSE_REPOSITORIES", "/onboarding/repositories"],
    ["INVITE_TEAM", "/onboarding/invite"],
  ] as const)("an owner at %s lands on %s from every signed-in URL", (step, target) => {
    for (const path of APP_PATHS) expect(landing(meFor(step), path)).toBe(target);
  });

  it("a finished company opens the app and sends onboarding URLs home", () => {
    const me = meFor("DONE");
    expect(redirectFor(me, "/home")).toBeNull();
    expect(redirectFor(me, "/workspace/1")).toBeNull();
    for (const path of APP_PATHS.filter((p) => p.startsWith("/onboarding"))) expect(landing(me, path)).toBe("/home");
  });

  it.each(["CONNECT_GITHUB", "CHOOSE_REPOSITORIES"] as const)(
    "members never see the GitHub steps (%s → still being set up)", (step) => {
      for (const path of APP_PATHS) expect(landing(meFor(step, { owner: false }), path)).toBe("/onboarding/pending");
    });

  it("a member of a finished company opens the app", () => {
    expect(redirectFor(meFor("DONE", { owner: false }), "/home")).toBeNull();
  });
});
