import { Link } from "react-router-dom";
import { ArrowRight, Check, FlaskConical, FolderTree, KeyRound, PlugZap, SquareTerminal, UserPlus, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Kbd } from "@/components/ui/kbd";
import { PageHero, SectionHeading } from "@/components/marketing/page-hero";
import { ContactCard } from "@/components/marketing/contact-card";
import { StepTimeline, type Step } from "@/components/effects/step-timeline";
import { GithubIcon } from "@/components/ui/github-icon";

function Aside({ children }: { children: React.ReactNode }) {
  return <div className="rounded-xl border border-line bg-panel p-4 text-[13px]">{children}</div>;
}

const STEPS: Step[] = [
  {
    icon: KeyRound,
    title: "Sign in with GitHub",
    body: "The project owner signs in with GitHub. secureDev only reads your username and email; it never asks for your password or your repositories at this step.",
    aside: (
      <Aside>
        <span className="flex items-center gap-2 rounded-lg bg-action px-3 py-2 font-semibold text-on-action">
          <GithubIcon className="size-4" /> Continue with GitHub
        </span>
        <p className="mt-2 text-xs text-muted">Reads: username, email</p>
      </Aside>
    ),
  },
  {
    icon: PlugZap,
    title: "Install the secureDev GitHub App",
    body: "Pick exactly which repositories secureDev may use. It keeps a private mirror of them on your server, and pushes go through the app, never through a developer's own account.",
    aside: (
      <Aside>
        <p className="font-semibold">Repository access</p>
        <ul className="mt-2 space-y-1.5 font-mono text-xs">
          <li className="flex items-center gap-2"><Check className="size-3.5 text-ok" />spendlens</li>
          <li className="flex items-center gap-2"><Check className="size-3.5 text-ok" />erp-api</li>
          <li className="flex items-center gap-2 text-muted"><X className="size-3.5" />private-finance</li>
        </ul>
      </Aside>
    ),
  },
  {
    icon: FolderTree,
    title: "Connect a project",
    body: "Choose the repository and its stack: Java with Maven, Node.js or Python. secureDev prepares the project's packages once, so every workspace opens ready to run.",
    aside: (
      <Aside>
        <p className="font-semibold">spendlens</p>
        <p className="mt-1 font-mono text-xs text-muted">Java 21 · Maven</p>
        <p className="mt-3 flex items-center gap-2 text-xs"><span className="size-2 rounded-full bg-ok" />Packages ready · mirror synced</p>
      </Aside>
    ),
  },
  {
    icon: FlaskConical,
    title: "Set your test gate",
    body: "Give the command that runs your tests and, if you like, a minimum coverage. Only you can change it; developers can't skip it.",
    aside: (
      <Aside>
        <p className="font-semibold">Test gate</p>
        <p className="mt-2 rounded-md bg-ground px-2.5 py-1.5 font-mono text-xs">mvn -o test</p>
        <p className="mt-2 text-xs text-muted">Minimum coverage: 70%</p>
      </Aside>
    ),
  },
  {
    icon: UserPlus,
    title: "Invite your developers",
    body: "Invite a developer by email and share the whole project or only the folder they need. They see nothing outside it, and you can remove access at any time.",
    aside: (
      <Aside>
        <p className="font-semibold">intern1</p>
        <p className="mt-1 font-mono text-xs text-muted">Access: src/billing/ only</p>
        <span className="mt-3 inline-block rounded-md bg-context px-2 py-0.5 text-[11px] font-bold text-on-context">MEMBER</span>
      </Aside>
    ),
  },
  {
    icon: SquareTerminal,
    title: "They code, test and push",
    body: "Each developer works in the browser on their own branch. One button runs your tests and pushes when they pass. You review and merge the pull request on GitHub.",
    aside: (
      <Aside>
        <p className="flex items-center gap-2 font-semibold">Test &amp; push <Kbd>Ctrl Enter</Kbd></p>
        <p className="mt-2 flex items-center gap-2 text-xs"><Check className="size-3.5 text-ok" />Tests passed 55/55</p>
        <p className="mt-1 flex items-center gap-2 text-xs"><Check className="size-3.5 text-ok" />Pull request opened</p>
      </Aside>
    ),
  },
];

export function HowItWorksPage() {
  return (
    <>
      <PageHero
        eyebrow="How it works"
        title={<>Set up once. <span className="text-action">Share safely with every remote developer.</span></>}
        subtitle="Connect GitHub, choose what each person can see, and let your team code from anywhere. Your repository never leaves your server."
        actions={
          <>
            <Button asChild size="lg"><Link to="/get-started">Get started <ArrowRight /></Link></Button>
            <Button size="lg" variant="outline" onClick={() => document.getElementById("setup")?.scrollIntoView({ behavior: "smooth" })}>Read the steps</Button>
          </>
        }
      />

      <section id="setup" aria-labelledby="setup-title" className="mx-auto max-w-5xl scroll-mt-20 px-4 py-20 sm:px-6">
        <SectionHeading eyebrow="Project setup" title={<span id="setup-title">From repository to remote team in six steps</span>} text="Scroll down: each step is ticked off as you pass it." />
        <div className="mt-14">
          <StepTimeline steps={STEPS} />
        </div>
      </section>

      <section aria-labelledby="result" className="border-y border-line bg-panel/40">
        <div className="mx-auto max-w-6xl px-4 py-20 sm:px-6">
          <SectionHeading center eyebrow="The result" title={<span id="result">Your team moves fast. Your code stays put.</span>} />
          <div className="mt-12 grid gap-6 md:grid-cols-2">
            <div className="rounded-2xl border border-line bg-panel p-7">
              <h3 className="font-semibold">What developers get</h3>
              <ul className="mt-4 space-y-3 text-sm text-muted">
                {["A ready workspace in the browser, no setup", "The editor, terminal and tests they know", "Their own branch and one-button push"].map((t) => (
                  <li key={t} className="flex gap-3"><Check className="mt-0.5 size-4 shrink-0 text-action" aria-hidden="true" />{t}</li>
                ))}
              </ul>
            </div>
            <div className="rounded-2xl border border-line bg-panel p-7">
              <h3 className="font-semibold">What you keep</h3>
              <ul className="mt-4 space-y-3 text-sm text-muted">
                {["The repository, on your own server", "Control over who sees which folder", "A full audit log and tested pull requests"].map((t) => (
                  <li key={t} className="flex gap-3"><Check className="mt-0.5 size-4 shrink-0 text-context" aria-hidden="true" />{t}</li>
                ))}
              </ul>
            </div>
          </div>
        </div>
      </section>

      <ContactCard />
    </>
  );
}
