import { Link } from "react-router-dom";
import { MessagesSquare } from "lucide-react";
import { Button } from "@/components/ui/button";
import { GridPattern } from "@/components/ui/border-beam";

/** "Talk to us" card used at the end of How it works and Pricing. */
export function ContactCard({
  title = "Want help setting up secureDev?",
  text = "Tell us about your team and projects. We'll help you connect your first repository and invite your developers.",
}: { title?: string; text?: string }) {
  return (
    <section className="mx-auto max-w-6xl px-4 py-20 sm:px-6">
      <div className="relative overflow-hidden rounded-3xl border border-line bg-panel px-6 py-12 sm:px-12">
        <GridPattern />
        <div className="relative flex flex-wrap items-center gap-8">
          <span className="grid size-14 shrink-0 place-items-center rounded-2xl bg-action/10 text-action">
            <MessagesSquare className="size-7" aria-hidden="true" />
          </span>
          <div className="min-w-0 flex-[1_1_320px]">
            <h2 className="text-2xl font-bold tracking-tight sm:text-3xl">{title}</h2>
            <p className="mt-2 max-w-xl text-muted">{text}</p>
          </div>
          <div className="flex flex-wrap gap-3">
            <Button asChild size="lg"><Link to="/contact">Contact us</Link></Button>
            <Button asChild size="lg" variant="outline"><Link to="/get-started">Get started</Link></Button>
          </div>
        </div>
      </div>
    </section>
  );
}
