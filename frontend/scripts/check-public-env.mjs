// VITE_* values are bundled into the browser code: a name that sounds like a secret is refused (run by `npm run lint`).
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";

const FORBIDDEN = /SECRET|TOKEN|KEY|PASSWORD|PRIVATE/;
const root = new URL("..", import.meta.url).pathname;
const files = [".env.example", "vite.config.ts", "vitest.config.ts"];
(function walk(dir) {
  for (const name of readdirSync(join(root, dir))) {
    const path = join(dir, name);
    if (statSync(join(root, path)).isDirectory()) walk(path);
    else if (/\.(ts|tsx|js|jsx|mjs)$/.test(name)) files.push(path);
  }
})("src");

const offenders = new Set();
for (const file of files) {
  let text;
  try { text = readFileSync(join(root, file), "utf8"); } catch { continue; }
  for (const [name] of text.matchAll(/VITE_[A-Z0-9_]+/g)) {
    if (FORBIDDEN.test(name)) offenders.add(`${name} (${file})`);
  }
}
if (offenders.size > 0) {
  console.error("VITE_* names are public and must not look like secrets:\n  " + [...offenders].join("\n  "));
  process.exit(1);
}
console.log(`public env check: ${files.length} files, no secret-like VITE_* names`);
