import { Link } from "react-router-dom";
import { ArrowRight, Laptop, Server } from "lucide-react";
import { GithubIcon } from "@/components/ui/github-icon";
import { Button } from "@/components/ui/button";
import { PageHero, SectionHeading } from "@/components/marketing/page-hero";
import { AuditLogPreview } from "@/components/marketing/previews";
import { FEATURES } from "@/data/features";

const FLOW = [
  { icon: Laptop, title: "Developer's laptop", text: "Only a browser tab. Nothing is saved on the device." },
  { icon: Server, title: "secureDev on your VPS", text: "Workspaces, sandboxes, tests and the audit log." },
  { icon: GithubIcon, title: "GitHub", text: "Tested branches arrive as pull requests for you to review." },
];

export function FeaturesPage() {
  return (
    <>
      <PageHero
        eyebrow="Features"
        title={<>Every safeguard your code needs, <span className="text-action">built into one browser IDE</span></>}
        subtitle="Developers get a fast, familiar editor. You keep control of where the code lives, who can see it, and what reaches GitHub."
        actions={<Button asChild size="lg"><Link to="/get-started">Get started <ArrowRight /></Link></Button>}
      />

      <section aria-labelledby="main-features" className="mx-auto max-w-6xl px-4 py-20 sm:px-6">
        <SectionHeading center eyebrow="Main features" title={<span id="main-features">Six features, one goal: your code stays yours</span>} />
        <div className="mt-12 grid gap-6 sm:grid-cols-2 lg:grid-cols-3">
          {FEATURES.map((f) => (
            <article key={f.title} className="group flex flex-col rounded-2xl border border-line bg-panel p-7 transition-colors hover:border-action/50">
              <span className="grid size-12 place-items-center rounded-xl bg-action/10 text-action">
                <f.icon className="size-6" aria-hidden="true" />
              </span>
              <h3 className="mt-5 text-lg font-semibold">{f.title}</h3>
              <p className="mt-2 flex-1 text-sm leading-relaxed text-muted">{f.text}</p>
              <span className="mt-5 self-start rounded-md border border-line px-2 py-0.5 text-[11px] font-bold tracking-wide text-muted">{f.tag}</span>
            </article>
          ))}
        </div>
      </section>

      <section aria-labelledby="what-is" className="border-y border-line bg-panel/40">
        <div className="mx-auto grid max-w-6xl items-start gap-12 px-4 py-20 sm:px-6 lg:grid-cols-[1.1fr_1fr]">
          <div>
            <SectionHeading
              eyebrow="Overview"
              title={<span id="what-is">What secureDev is</span>}
              text="secureDev is a browser IDE that runs on your own server. You connect your GitHub repositories once, then share a whole project or one folder with each developer. They write, run and test code in the browser, and every push goes through your tests first."
            />
            <ol className="mt-10 space-y-4">
              {FLOW.map((s, i) => (
                <li key={s.title} className="flex gap-4">
                  <span className="relative flex flex-col items-center">
                    <span className="grid size-11 place-items-center rounded-xl border border-line bg-ground text-action">
                      <s.icon className="size-5" aria-hidden="true" />
                    </span>
                    {i < FLOW.length - 1 && <span aria-hidden="true" className="mt-1 h-6 w-0.5 bg-gradient-to-b from-action to-context" />}
                  </span>
                  <div className="pt-1">
                    <p className="font-semibold">{s.title}</p>
                    <p className="text-sm text-muted">{s.text}</p>
                  </div>
                </li>
              ))}
            </ol>
          </div>
          <div className="space-y-4">
            <p className="text-sm text-muted">What an owner sees for one project:</p>
            <AuditLogPreview />
          </div>
        </div>
      </section>

      <section className="mx-auto max-w-6xl px-4 py-20 text-center sm:px-6">
        <h2 className="text-3xl font-bold tracking-tight">See how the setup works</h2>
        <p className="mx-auto mt-3 max-w-xl text-muted">From connecting GitHub to your first tested push, step by step.</p>
        <div className="mt-8 flex flex-wrap justify-center gap-3">
          <Button asChild size="lg" variant="outline"><Link to="/how-it-works">How it works</Link></Button>
          <Button asChild size="lg"><Link to="/get-started">Get started</Link></Button>
        </div>
      </section>
    </>
  );
}
