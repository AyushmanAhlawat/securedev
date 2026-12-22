import { useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { Bell, LogOut, Search } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Kbd } from "@/components/ui/kbd";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { Logo } from "@/components/layout/logo";
import { ThemeMenu } from "@/components/layout/theme-menu";
import { ACTIVITY, FEED, PROJECTS, type FeedItem, type ProjectRow } from "@/data/mock";
import { cn } from "@/lib/utils";

const STATUS: Record<ProjectRow["status"], { label: string; dot: string }> = {
  ready: { label: "Ready", dot: "bg-ok" },
  creating: { label: "Creating…", dot: "bg-warn" },
  failed: { label: "Failed", dot: "bg-bad" },
};
const TESTS: Record<ProjectRow["tests"], string> = { passed: "text-ok", failed: "text-bad", none: "text-muted" };
const KIND: Record<FeedItem["kind"], "bad" | "action" | "outline"> = { BREAKING: "bad", RELEASE: "action", NOTICE: "outline" };
const TONE = { ok: "bg-ok", bad: "bg-bad", action: "bg-action", context: "bg-context" } as const;

function isTyping(target: EventTarget | null) {
  const el = target as HTMLElement | null;
  return !!el && (el.tagName === "INPUT" || el.tagName === "TEXTAREA" || el.tagName === "SELECT" || el.isContentEditable);
}

export function HomePage() {
  const navigate = useNavigate();
  const searchRef = useRef<HTMLInputElement>(null);
  const [query, setQuery] = useState("");
  const [active, setActive] = useState(0);
  const [feed, setFeed] = useState(FEED);
  const unread = feed.filter((f) => f.unread).length;

  const projects = useMemo(
    () => PROJECTS.filter((p) => `${p.name} ${p.stack} ${p.scope}`.toLowerCase().includes(query.toLowerCase())),
    [query],
  );

  // Ctrl/Cmd K focuses search; J/K move through projects; Enter opens the selected one.
  useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        searchRef.current?.focus();
        return;
      }
      if (isTyping(e.target) || e.ctrlKey || e.metaKey || e.altKey) return;
      if (e.key === "j") setActive((i) => Math.min(i + 1, projects.length - 1));
      if (e.key === "k") setActive((i) => Math.max(i - 1, 0));
      if (e.key === "Enter" && projects[active]) navigate(`/workspace/${projects[active].id}`);
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [projects, active, navigate]);

  return (
    <div className="min-h-screen">
      <header className="flex flex-wrap items-center gap-4 border-b border-line bg-panel px-4 py-3 sm:px-6">
        <Logo to="/home" />
        <label className="flex h-10 min-w-0 flex-[1_1_280px] items-center gap-2.5 rounded-lg border border-line bg-ground px-3 text-muted focus-within:border-action sm:max-w-xl">
          <Search className="size-4 shrink-0" aria-hidden="true" />
          <span className="sr-only">Search projects</span>
          <input
            ref={searchRef}
            value={query}
            onChange={(e) => {
              setQuery(e.target.value);
              setActive(0);
            }}
            onKeyDown={(e) => {
              if (e.key === "Enter" && projects[0]) navigate(`/workspace/${projects[0].id}`);
              if (e.key === "Escape") e.currentTarget.blur();
            }}
            placeholder="Jump to project, file or command"
            className="min-w-0 flex-1 bg-transparent text-sm text-ink placeholder:text-muted focus:outline-none"
          />
          <Kbd>Ctrl K</Kbd>
        </label>
        <div className="ml-auto flex items-center gap-3">
          <ThemeMenu />
          <a
            href="#whats-new"
            aria-label={`What's new, ${unread} unread`}
            className="relative grid size-10 place-items-center rounded-lg border border-line text-ink hover:bg-selected"
          >
            <Bell className="size-[18px]" aria-hidden="true" />
            {unread > 0 && (
              <span className="absolute -right-1.5 -top-1.5 grid h-[18px] min-w-[18px] place-items-center rounded-full bg-action px-1 text-[11px] font-bold text-on-action">
                {unread}
              </span>
            )}
          </a>
          <span className="grid size-9 place-items-center rounded-full bg-context text-[13px] font-bold text-on-context" aria-label="Signed in as AyushmanAhlawat">
            AA
          </span>
          <Button asChild variant="ghost" size="icon" aria-label="Sign out">
            <Link to="/login">
              <LogOut />
            </Link>
          </Button>
        </div>
      </header>

      <div className="mx-auto flex max-w-[1440px] flex-wrap gap-6 p-4 sm:p-6">
        <main className="flex min-w-0 flex-[999_1_600px] flex-col gap-5">
          <h1 className="sr-only">Home</h1>
          <section className="flex flex-wrap items-center gap-4 rounded-xl border border-action bg-action/5 p-5">
            <div className="min-w-0 flex-[1_1_320px]">
              <p className="text-xs font-semibold uppercase tracking-wider text-action">Resume where you left off</p>
              <p className="mt-1.5 text-xl font-bold">spendlens</p>
              <p className="mt-1.5 truncate font-mono text-[13px] text-muted">
                securedev/AyushmanAhlawat/f-test · 3 unsaved changes · tests passed
              </p>
            </div>
            <Button asChild>
              <Link to="/workspace/spendlens">
                Open workspace <Kbd className="border-on-action/40">Enter</Kbd>
              </Link>
            </Button>
          </section>

          <Card className="overflow-hidden">
            <CardHeader>
              <CardTitle>Your projects</CardTitle>
              <span className="text-xs text-muted">{projects.length} shared with you</span>
              <span className="ml-auto hidden text-xs text-muted sm:inline">
                Move <Kbd>J</Kbd> <Kbd>K</Kbd> · open <Kbd>Enter</Kbd>
              </span>
            </CardHeader>
            <div className="overflow-x-auto">
              <ul role="listbox" aria-label="Projects" className="min-w-[720px]">
                {projects.map((p, i) => (
                  <li key={p.id} role="option" aria-selected={i === active}>
                    <Link
                      to={`/workspace/${p.id}`}
                      onMouseEnter={() => setActive(i)}
                      className={cn(
                        "grid grid-cols-[minmax(180px,1.4fr)_110px_minmax(150px,1fr)_130px_120px] items-center gap-3 border-b border-line px-5 py-3.5",
                        i === active ? "bg-selected" : "hover:bg-selected/60",
                      )}
                    >
                      <span className="min-w-0">
                        <span className="block font-semibold">{p.name}</span>
                        <span className="mt-0.5 block font-mono text-xs text-muted">{p.stack}</span>
                      </span>
                      <Badge className="justify-self-start">{p.role}</Badge>
                      <span className="font-mono text-xs text-muted">{p.scope}</span>
                      <span className="flex items-center gap-2 text-[13px]">
                        <span className={cn("size-2 rounded-full", STATUS[p.status].dot)} aria-hidden="true" />
                        {STATUS[p.status].label}
                      </span>
                      <span className={cn("text-[13px] font-semibold", TESTS[p.tests])}>{p.testsLabel}</span>
                    </Link>
                  </li>
                ))}
                {projects.length === 0 && <li className="px-5 py-8 text-center text-sm text-muted">No project matches "{query}".</li>}
              </ul>
            </div>
          </Card>

          <Card className="overflow-hidden">
            <CardHeader>
              <CardTitle>Recent activity</CardTitle>
              <span className="text-xs text-muted">your test runs and pushes</span>
            </CardHeader>
            <ul>
              {ACTIVITY.map((a) => (
                <li key={a.id} className="flex flex-wrap items-center gap-x-3.5 gap-y-1 border-b border-line px-5 py-3 text-[13px] last:border-0">
                  <span className={cn("size-2 rounded-full", TONE[a.tone])} aria-hidden="true" />
                  <span className="min-w-36 font-semibold">{a.what}</span>
                  <span className="flex-[1_1_240px] font-mono text-xs text-muted">{a.detail}</span>
                  <span className="text-xs text-muted">{a.when}</span>
                </li>
              ))}
            </ul>
          </Card>

          <p className="flex flex-wrap gap-x-5 gap-y-2 text-xs text-muted">
            <span><Kbd>Ctrl K</Kbd> search</span>
            <span><Kbd>J</Kbd> <Kbd>K</Kbd> move</span>
            <span><Kbd>Enter</Kbd> open workspace</span>
            <span><Kbd>Ctrl Enter</Kbd> test and push (in workspace)</span>
          </p>
        </main>

        <aside id="whats-new" aria-labelledby="feed-title" className="min-w-0 flex-[1_1_320px] self-start">
          <Card>
            <CardHeader>
              <CardTitle id="feed-title">What's new</CardTitle>
              {unread > 0 && <Badge variant="action">{unread} unread</Badge>}
              <Button
                variant="link"
                size="sm"
                className="ml-auto h-auto text-xs"
                onClick={() => setFeed((f) => f.map((x) => ({ ...x, unread: false })))}
                disabled={unread === 0}
              >
                Mark all read
              </Button>
            </CardHeader>
            <ul>
              {feed.map((f) => (
                <li key={f.id} className="flex gap-3 border-b border-line px-5 py-4 last:border-0">
                  <span className={cn("mt-1.5 size-2 shrink-0 rounded-full", f.unread ? "bg-action" : "bg-transparent")} aria-hidden="true" />
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
                      <Badge variant={KIND[f.kind]} className="text-[10px]">{f.kind}</Badge>
                      <span>{f.project}</span>
                      <span>· {f.when}</span>
                      {f.unread && <span className="sr-only">Unread</span>}
                    </div>
                    <p className="mt-1.5 font-semibold leading-snug">{f.title}</p>
                    <p className="mt-1 text-[13px] leading-relaxed text-muted">{f.body}</p>
                  </div>
                </li>
              ))}
            </ul>
          </Card>
        </aside>
      </div>
    </div>
  );
}
