// Example plans. Replace [PRICE] and adjust limits before launch.
export type Plan = {
  id: string;
  name: string;
  tagline: string;
  price: string;
  period: string;
  cta: { label: string; to: string };
  featured?: boolean;
  includesLabel: string;
  features: string[];
};

export const PLANS: Plan[] = [
  {
    id: "starter",
    name: "Starter",
    tagline: "A small team on one server",
    price: "₹[PRICE]",
    period: "per month",
    cta: { label: "Get started", to: "/get-started" },
    includesLabel: "Includes",
    features: [
      "Up to 5 developers",
      "Up to 3 projects",
      "Browser IDE with terminal",
      "Share a whole project or one folder",
      "No download, no .git, 10-line copy limit",
      "Watermark and audit log",
      "Email support",
    ],
  },
  {
    id: "team",
    name: "Team",
    tagline: "Growing teams and agencies",
    price: "₹[PRICE]",
    period: "per month",
    cta: { label: "Get started", to: "/get-started" },
    featured: true,
    includesLabel: "Everything in Starter, plus",
    features: [
      "Up to 25 developers",
      "Unlimited projects",
      "Tests must pass before every push",
      "Minimum test coverage rule",
      "Shared package layers for fast starts",
      "What's new feed for project owners",
      "Audit log export",
    ],
  },
  {
    id: "enterprise",
    name: "Enterprise",
    tagline: "Your servers, your rules",
    price: "Custom",
    period: "talk to us",
    cta: { label: "Contact sales", to: "/contact" },
    includesLabel: "Everything in Team, plus",
    features: [
      "Unlimited developers",
      "Installed on your VPS or data centre",
      "Custom copy and network rules",
      "Help connecting your repositories",
      "Onboarding for your team",
      "Priority support",
    ],
  },
];
