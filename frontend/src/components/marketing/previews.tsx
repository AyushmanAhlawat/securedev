import { Kbd } from "@/components/ui/kbd";
import { BorderBeam } from "@/components/ui/border-beam";

const CODE = [
  ["kw", "public final class ", "tx", "BranchNamePolicyImpl {"],
  ["kw", "    private static final ", "tx", "String PREFIX = ", "st", '"securedev/";'],
  ["cm", "    // securedev/<login>/<name>"],
  ["kw", "    public ", "tx", "String toBranchName(String login, String name) {"],
  ["kw", "        return ", "tx", "PREFIX + login + ", "st", '"/"', "tx", " + name;"],
  ["tx", "    }"],
  ["tx", "}"],
];
const TONE: Record<string, string> = { kw: "text-context", tx: "text-ink", st: "text-action", cm: "text-muted" };

/** Small picture of the workspace (IDE). The real IDE keeps its own design. */
export function IdePreview() {
  return (
    <div className="relative overflow-hidden rounded-2xl border border-line bg-panel text-left shadow-2xl shadow-black/30">
      <div className="flex items-center gap-3 border-b border-line px-4 py-2.5">
        <div className="flex gap-1.5" aria-hidden="true">
          <span className="size-3 rounded-full bg-line" /><span className="size-3 rounded-full bg-line" /><span className="size-3 rounded-full bg-line" />
        </div>
        <span className="truncate font-mono text-xs text-muted">spendlens / <span className="text-context">securedev/you/f-test</span></span>
        <span className="ml-auto hidden items-center gap-2 rounded-md bg-action px-2.5 py-1 text-xs font-semibold text-on-action sm:flex">
          Test &amp; push <Kbd className="border-on-action/40">Ctrl Enter</Kbd>
        </span>
      </div>
      <div className="grid grid-cols-[150px_1fr] max-sm:grid-cols-1">
        <ul className="border-r border-line py-3 font-mono text-xs text-muted max-sm:hidden">
          <li className="px-4 py-1">▾ src/main/java</li>
          <li className="bg-selected px-7 py-1 text-ink">BranchPolicy.java</li>
          <li className="px-7 py-1">GitService.java</li>
          <li className="px-4 py-1">▸ src/test</li>
          <li className="px-4 py-1">pom.xml</li>
        </ul>
        <div className="min-w-0">
          <pre className="overflow-x-auto px-4 py-3 font-mono text-[12.5px] leading-6">
            {CODE.map((l, i) => (
              <div key={i} className="flex">
                <span className="w-7 shrink-0 select-none text-right text-muted/60">{i + 1}</span>
                <span className="whitespace-pre pl-4">
                  {Array.from({ length: l.length / 2 }, (_, j) => <span key={j} className={TONE[l[j * 2]]}>{l[j * 2 + 1]}</span>)}
                </span>
              </div>
            ))}
          </pre>
          <div className="border-t border-line bg-ground px-4 py-3 font-mono text-xs leading-5">
            <div><span className="text-action">dev@spendlens</span> $ mvn -o test</div>
            <div className="text-muted">[INFO] Tests run: 55, Failures: 0</div>
            <div className="font-semibold text-ok">[INFO] BUILD SUCCESS</div>
          </div>
        </div>
      </div>
      <div className="flex flex-wrap gap-x-5 gap-y-1 bg-context px-4 py-1.5 text-xs font-medium text-on-context">
        <span>f-test</span><span>Tests passed 55/55</span><span>Copy limit 10 lines</span>
      </div>
      <BorderBeam />
    </div>
  );
}

const LOG = [
  { tone: "bg-warn", what: "Copy blocked", detail: "14 lines · BillingService.java", who: "intern1", when: "15:42" },
  { tone: "bg-action", what: "Branch pushed", detail: "securedev/intern1/invoice-fix", who: "intern1", when: "15:38" },
  { tone: "bg-ok", what: "Tests passed", detail: "55/55 · 1m 12s", who: "intern1", when: "15:37" },
  { tone: "bg-muted", what: "Workspace opened", detail: "spendlens", who: "intern1", when: "11:09" },
  { tone: "bg-context", what: "Folder shared", detail: "src/billing/ → intern1", who: "owner", when: "11:05" },
];

/** Sample audit log rows, to show owners what they get. */
export function AuditLogPreview() {
  return (
    <div className="overflow-hidden rounded-2xl border border-line bg-panel">
      <div className="flex items-center gap-3 border-b border-line px-5 py-3.5">
        <p className="text-sm font-semibold">Audit log</p>
        <span className="rounded-md bg-action/10 px-2 py-0.5 text-[11px] font-bold text-action">LIVE</span>
        <span className="ml-auto text-xs text-muted">spendlens · today</span>
      </div>
      <ul className="divide-y divide-line">
        {LOG.map((r) => (
          <li key={r.what + r.when} className="flex flex-wrap items-center gap-x-3 gap-y-0.5 px-5 py-3 text-[13px]">
            <span className={`size-2 shrink-0 rounded-full ${r.tone}`} aria-hidden="true" />
            <span className="min-w-28 font-semibold">{r.what}</span>
            <span className="min-w-0 flex-[1_1_160px] truncate font-mono text-xs text-muted">{r.detail}</span>
            <span className="font-mono text-xs text-muted">{r.who} · {r.when}</span>
          </li>
        ))}
      </ul>
      <p className="border-t border-line px-5 py-2.5 text-[11px] text-muted">Sample data</p>
    </div>
  );
}
