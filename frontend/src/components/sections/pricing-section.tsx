import { Link } from "react-router-dom";
import { Check } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { BorderBeam } from "@/components/ui/border-beam";
import { PLANS } from "@/data/plans";
import { cn } from "@/lib/utils";

/** The three plan cards. */
export function PricingCards() {
  return (
    <div className="grid gap-6 lg:grid-cols-3">
      {PLANS.map((plan) => (
        <article
          key={plan.id}
          className={cn("relative flex flex-col rounded-2xl border border-line bg-panel p-7", plan.featured && "border-action/60 lg:-mt-4 lg:pb-11")}
        >
          <div className="flex items-center gap-2">
            <h3 className="text-lg font-semibold">{plan.name}</h3>
            {plan.featured && <Badge variant="action">Most popular</Badge>}
          </div>
          <p className="mt-1 text-sm text-muted">{plan.tagline}</p>
          <p className="mt-6 flex items-baseline gap-2">
            <span className="text-4xl font-bold tracking-tight">{plan.price}</span>
            <span className="text-sm text-muted">{plan.period}</span>
          </p>
          <Button asChild variant={plan.featured ? "default" : "outline"} className="mt-6 w-full">
            <Link to={plan.cta.to}>{plan.cta.label}</Link>
          </Button>
          <p className="mt-7 text-xs font-semibold uppercase tracking-wider text-muted">{plan.includesLabel}</p>
          <ul className="mt-3 space-y-3 text-sm">
            {plan.features.map((f) => (
              <li key={f} className="flex gap-3">
                <Check className="mt-0.5 size-4 shrink-0 text-action" aria-hidden="true" />
                <span>{f}</span>
              </li>
            ))}
          </ul>
          {plan.featured && <BorderBeam />}
        </article>
      ))}
    </div>
  );
}
