import { Link } from "react-router-dom";
import { ArrowRight, Check, FolderTree, KeyRound, PlugZap, UserPlus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { PageHero, SectionHeading } from "@/components/marketing/page-hero";
import { StepTimeline, type Step } from "@/components/effects/step-timeline";
import { appConfig } from "@/config";

const STEPS: Step[] = [
  {
    icon: KeyRound,
    title: "Create your company account",
    body: (
      <>
        <p>Sign up with your name, email and a password, confirm your email, add your company and set up an authenticator app.</p>
        <Button asChild className="mt-5"><Link to={appConfig.routes.signUp}>Create your account</Link></Button>
      </>
    ),
  },
  {
    icon: PlugZap,
    title: "Install the GitHub App on your repositories",
    body: "Then connect GitHub for your company by installing the secureDev GitHub App. Choose only the repositories you want to share. You can add or remove repositories later in GitHub.",
  },
  {
    icon: FolderTree,
    title: "Connect your first project",
    body: "Pick a repository and its stack (Java with Maven, Node.js or Python). Add the command that runs your tests if you want pushes to be tested first.",
  },
  {
    icon: UserPlus,
    title: "Invite your team",
    body: "Invite each developer by email with a role, and choose the whole project or one folder. They follow the link, set a password and an authenticator app, and find the project on their home page.",
  },
];

const NEED = [
  "Admin access to the GitHub repositories you want to share",
  "Your developers' email addresses",
  "The command that runs your tests (optional)",
];

export function GetStartedPage() {
  return (
    <>
      <PageHero
        eyebrow="Get started"
        title={<>Set up secureDev <span className="text-action">for your team</span></>}
        subtitle="Four steps from your GitHub repository to a remote team coding safely in the browser. Follow them in order."
        actions={
          <>
            <Button asChild size="lg"><Link to={appConfig.routes.signUp}>Create your account</Link></Button>
            <Button asChild size="lg" variant="outline"><Link to={appConfig.routes.signIn}>I already have an account</Link></Button>
          </>
        }
      />

      <section className="mx-auto grid max-w-6xl gap-12 px-4 py-20 sm:px-6 lg:grid-cols-[1fr_20rem]">
        <div>
          <SectionHeading eyebrow="Setup" title="Your first project, step by step" />
          <div className="mt-12"><StepTimeline steps={STEPS} /></div>
        </div>
        <aside className="space-y-6 lg:sticky lg:top-24 lg:self-start">
          <Card>
            <CardContent>
              <h2 className="font-semibold">Before you start</h2>
              <ul className="mt-4 space-y-3 text-sm text-muted">
                {NEED.map((n) => (
                  <li key={n} className="flex gap-3"><Check className="mt-0.5 size-4 shrink-0 text-action" aria-hidden="true" />{n}</li>
                ))}
              </ul>
            </CardContent>
          </Card>
          <Card>
            <CardContent>
              <h2 className="font-semibold">Joining someone's team?</h2>
              <p className="mt-2 text-sm text-muted">You don't need to set anything up. Ask your company to invite your email, then follow the link in the invite.</p>
              <Button asChild variant="outline" className="mt-4 w-full"><Link to={appConfig.routes.signIn}>Sign in <ArrowRight /></Link></Button>
            </CardContent>
          </Card>
          <p className="text-sm text-muted">Stuck? <Link to="/contact" className="font-semibold text-action hover:underline">Contact us</Link> and we'll help you set up.</p>
        </aside>
      </section>
    </>
  );
}
