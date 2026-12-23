import { describe, expect, it } from "vitest";
import { copyAllowed, linesIn } from "@/lib/copy-guard";

describe("the copy limit", () => {
  it("counts lines, a trailing line break not being a line of its own", () => {
    expect(linesIn("")).toBe(0);
    expect(linesIn("one")).toBe(1);
    expect(linesIn("one\n")).toBe(1);
    expect(linesIn("one\ntwo\nthree")).toBe(3);
  });

  it("allows copies up to the limit, and none when the limit is 0", () => {
    expect(copyAllowed("a\nb", 2)).toBe(true);
    expect(copyAllowed("a\nb\nc", 2)).toBe(false);
    expect(copyAllowed("a", 0)).toBe(false);
  });
});
