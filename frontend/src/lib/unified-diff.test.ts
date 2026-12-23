import { describe, expect, it } from "vitest";
import { originalFromDiff } from "@/lib/unified-diff";

const header = "diff --git a/f.txt b/f.txt\nindex 1..2 100644\n--- a/f.txt\n+++ b/f.txt\n";

describe("rebuilding the committed version from a unified diff", () => {
  it("a changed line in the middle (context kept, untouched lines around it copied)", () => {
    const original = "a\nb\nc\nd\ne\nf\ng\nh\n";
    const current = "a\nb\nc\nd\nE\nf\ng\nh\n";
    const diff = header + "@@ -2,7 +2,7 @@\n b\n c\n d\n-e\n+E\n f\n g\n h\n";
    expect(originalFromDiff(current, diff)).toBe(original);
  });

  it("lines added and removed in two hunks", () => {
    const original = "1\n2\n3\n4\n5\n6\n7\n8\n9\n10\n11\n12\n";
    const current = "1\nnew\n2\n3\n4\n5\n6\n7\n8\n9\n10\n12\n";
    const diff = header + "@@ -1,4 +1,5 @@\n 1\n+new\n 2\n 3\n 4\n@@ -8,5 +9,4 @@\n 8\n 9\n 10\n-11\n 12\n";
    expect(originalFromDiff(current, diff)).toBe(original);
  });

  it("a deleted file is rebuilt from the diff alone; a new file had nothing", () => {
    expect(originalFromDiff("", header + "@@ -1,2 +0,0 @@\n-one\n-two\n")).toBe("one\ntwo\n");
    expect(originalFromDiff("one\ntwo\n", header + "@@ -0,0 +1,2 @@\n+one\n+two\n")).toBe("");
  });

  it("keeps the missing final line break on either side", () => {
    expect(originalFromDiff("a\nB\n", header + "@@ -1,2 +1,2 @@\n a\n-b\n\\ No newline at end of file\n+B\n")).toBe("a\nb");
    expect(originalFromDiff("a\nB", header + "@@ -1,2 +1,2 @@\n a\n-b\n+B\n\\ No newline at end of file\n")).toBe("a\nb\n");
  });

  it("gives up (null) for binary files and diffs that do not match the file", () => {
    expect(originalFromDiff("", "diff --git a/x.png b/x.png\nBinary files a/x.png and b/x.png differ\n")).toBeNull();
    expect(originalFromDiff("x\ny\n", header + "@@ -1,2 +1,2 @@\n a\n-b\n+B\n")).toBeNull();
  });
});
