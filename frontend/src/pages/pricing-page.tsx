import { PageHero } from "@/components/marketing/page-hero";
import { ContactCard } from "@/components/marketing/contact-card";
import { PricingCards } from "@/components/sections/pricing-section";

export function PricingPage() {
  return (
    <>
      <PageHero
        eyebrow="Pricing"
        title={<>One price per team, <span className="text-action">no surprises</span></>}
        subtitle="Every plan keeps your code on your server. Pick the plan that fits your team size."
      />
      <section aria-label="Plans" className="mx-auto max-w-6xl px-4 pt-20 sm:px-6">
        <PricingCards />
        <p className="mt-8 text-center text-xs text-muted">Prices exclude GST. Billed monthly or yearly.</p>
      </section>
      <ContactCard title="Not sure which plan fits?" text="Tell us how many developers and projects you have, and we'll suggest the right plan or build a custom one." />
    </>
  );
}
