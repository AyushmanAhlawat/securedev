// Fails the build when the production bundle loads anything from another host: index.html src/href, CSS url() and
// @import must be local, and no file may name a font or CDN host (the CSP only allows 'self'). Run after vite build.
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, extname } from "node:path";

const dist = new URL("../dist/", import.meta.url).pathname;
const FORBIDDEN_HOSTS = /fonts\.googleapis\.com|fonts\.gstatic\.com|use\.typekit\.net|fonts\.bunny\.net|cdn\.jsdelivr\.net|unpkg\.com|cdnjs\.cloudflare\.com|use\.fontawesome\.com/;
const EXTERNAL_IN_HTML = /\b(?:src|href)\s*=\s*["'](?:https?:)?\/\//i;
const EXTERNAL_IN_CSS = /url\(\s*["']?(?:https?:)?\/\/|@import\s+(?:url\()?\s*["']?(?:https?:)?\/\//i;

function files(folder) {
  return readdirSync(folder).flatMap((name) => {
    const path = join(folder, name);
    return statSync(path).isDirectory() ? files(path) : [path];
  });
}

const problems = [];
for (const file of files(dist)) {
  const extension = extname(file);
  if (![".html", ".css", ".js"].includes(extension)) continue;
  const text = readFileSync(file, "utf8");
  const name = file.slice(dist.length);
  if (FORBIDDEN_HOSTS.test(text)) problems.push(`${name}: names a font/CDN host`);
  if (extension === ".html" && EXTERNAL_IN_HTML.test(text)) problems.push(`${name}: loads from another host`);
  if (extension === ".css" && EXTERNAL_IN_CSS.test(text)) problems.push(`${name}: url()/@import from another host`);
}

if (problems.length > 0) {
  console.error("build asset check failed:\n" + problems.join("\n"));
  process.exit(1);
}
console.log(`build asset check: ${files(dist).length} files, everything served from 'self'`);
