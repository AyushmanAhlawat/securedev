import { Link } from "react-router-dom";
import { ArrowRight, GitBranch, Stamp, SquareTerminal, PlugZap } from "lucide-react";
import { Button } from "@/components/ui/button";
import { GridPattern } from "@/components/ui/border-beam";
import { PageHero, SectionHeading } from "@/components/marketing/page-hero";
import { IdePreview } from "@/components/marketing/previews";
import { FEATURES } from "@/data/features";

const STEPS = [
  { icon: PlugZap, title: "Connect GitHub", text: "Install the secureDev GitHub App on the repositories you choose." },
  { icon: Stamp, title: "Share a project or folder", text: "Invite a developer to the whole project or only one folder." },
  { icon: SquareTerminal, title: "They code in the browser", text: "Each developer gets a ready workspace on their own branch." },
  { icon: GitBranch, title: "Tested pushes only", text: "Tests pass, the branch is pushed, you review the pull request." },
];

function MoreLink({ to, children }: { to: string; children: string }) {
  return (
    <Link to={to} className="group inline-flex items-center gap-1.5 text-sm font-semibold text-action">
      {children}
      <ArrowRight className="size-4 transition-transform group-hover:translate-x-0.5" aria-hidden="true" />
    </Link>
  );
}

export function LandingPage() {
  return (
    <>
      <PageHero
        eyebrow="Secure browser IDE on your own server"
        title={<>Let developers work on your code <span className="text-action">without handing it over</span></>}
        subtitle="secureDev gives remote developers and interns a browser IDE on your server. They can edit, run and push through tests, but they can't download, clone or copy your repository."
        actions={
          <>
            <Button asChild size="lg"><Link to="/get-started">Get started <ArrowRight /></Link></Button>
            <Button asChild size="lg" variant="outline"><Link to="/how-it-works">See how it works</Link></Button>
          </>
        }
      >
        <IdePreview />
      </PageHero>

      <section aria-labelledby="features-overview" className="mx-auto max-w-6xl px-4 py-20 sm:px-6">
        <div className="flex flex-wrap items-end justify-between gap-6">
          <SectionHeading eyebrow="Features" title={<span id="features-overview">Built for owners who share code with people they don't fully control</span>} />
          <MoreLink to="/features">Explore all features</MoreLink>
        </div>
        <div className="mt-10 grid gap-6 md:grid-cols-3">
          {FEATURES.slice(1, 4).map((f) => (
            <div key={f.title} className="rounded-2xl border border-line bg-panel p-7">
              <f.icon className="size-6 text-action" aria-hidden="true" />
              <h3 className="mt-4 font-semibold">{f.title}</h3>
              <p className="mt-2 text-sm leading-relaxed text-muted">{f.text}</p>
            </div>
          ))}
        </div>
      </section>

      <section aria-labelledby="how-overview" className="border-y border-line bg-panel/40">
        <div className="mx-auto max-w-6xl px-4 py-20 sm:px-6">
          <div className="flex flex-wrap items-end justify-between gap-6">
            <SectionHeading eyebrow="How it works" title={<span id="how-overview">Set up once, share with every remote developer</span>} />
            <MoreLink to="/how-it-works">See the full setup</MoreLink>
          </div>
          <ol className="mt-12 grid gap-8 md:grid-cols-4">
            {STEPS.map((s, i) => (
              <li key={s.title} className="relative">
                {i < STEPS.length - 1 && (
                  <span aria-hidden="true" className="absolute -right-8 left-12 top-5 hidden h-0.5 bg-gradient-to-r from-action to-context md:block" />
                )}
                <span className="relative grid size-10 place-items-center rounded-full border-2 border-action bg-ground font-mono text-sm font-bold text-action">{i + 1}</span>
                <h3 className="mt-5 flex items-center gap-2 font-semibold"><s.icon className="size-4 text-muted" aria-hidden="true" />{s.title}</h3>
                <p className="mt-2 text-sm leading-relaxed text-muted">{s.text}</p>
              </li>
            ))}
          </ol>
        </div>
      </section>

      <section aria-labelledby="pricing-overview" className="mx-auto max-w-6xl px-4 py-20 sm:px-6">
        <div className="grid items-center gap-10 rounded-3xl border border-line bg-panel p-8 sm:p-12 md:grid-cols-[1.3fr_1fr]">
          <div>
            <p className="text-sm font-semibold uppercase tracking-wider text-action">Pricing</p>
            <h2 id="pricing-overview" className="mt-3 text-3xl font-bold tracking-tight">Plans for every team size</h2>
            <p className="mt-4 text-muted">
              Starter for a small team on one server, Team for growing agencies, and Enterprise on your own servers with your own rules.
            </p>
          </div>
          <div className="flex flex-col gap-3 md:items-end">
            <Button asChild size="lg"><Link to="/pricing">View pricing</Link></Button>
            <MoreLink to="/contact">Need a custom plan? Talk to us</MoreLink>
          </div>
        </div>
      </section>

      <section className="mx-auto max-w-6xl px-4 pb-20 sm:px-6">
        <div className="relative overflow-hidden rounded-3xl border border-line bg-panel px-6 py-14 text-center sm:px-12">
          <GridPattern />
          <div className="relative">
            <h2 className="text-3xl font-bold tracking-tight sm:text-4xl">Give your next intern access today</h2>
            <p className="mx-auto mt-4 max-w-xl text-muted">Connect a repository, share one folder and watch the audit log. Your code stays where it is.</p>
            <div className="mt-8 flex flex-wrap justify-center gap-3">
              <Button asChild size="lg"><Link to="/get-started">Get started</Link></Button>
              <Button asChild size="lg" variant="outline"><Link to="/login">Sign in</Link></Button>
            </div>
          </div>
        </div>
      </section>
    </>
  );
}
