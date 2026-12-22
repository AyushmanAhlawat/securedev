# secureDev frontend

React 19 + Vite + TypeScript + Tailwind CSS v4, with components in the shadcn/ui style.

## Run it

```bash
npm install
npm run dev        # http://localhost:5173, proxies /api to Spring Boot on :8080
npm run build      # type-check + production build into dist/
```

## Pages

Public (no sign-in):

| Route | Page | File |
|---|---|---|
| `/` | Landing: hero, then a short overview of Features, How it works and Pricing | `src/pages/landing-page.tsx` |
| `/features` | Hero, six feature cards, "What secureDev is" overview with audit log preview | `src/pages/features-page.tsx` |
| `/how-it-works` | Hero, six-step setup with the scroll step line, result overview, contact card | `src/pages/how-it-works-page.tsx` |
| `/pricing` | Hero, three plan cards, contact card | `src/pages/pricing-page.tsx` |
| `/contact` | Hero, contact form, "Join the community" invitation | `src/pages/contact-page.tsx` |
| `/get-started` | Onboarding for new owners: four setup steps and a checklist | `src/pages/get-started-page.tsx` |
| `/login` | Sign in for people who already use secureDev | `src/pages/login-page.tsx` |

Signed-in (to be protected):

| Route | Page | File |
|---|---|---|
| `/home` | Home dashboard | `src/pages/home-page.tsx` |
| `/workspace/:projectId` | Placeholder: the IDE keeps its existing design | `src/pages/workspace-page.tsx` |

## Effects

- `src/components/effects/step-timeline.tsx`: vertical step line that fills as you scroll and ticks off each step,
  like the checks list on a pull request. Same idea as Aceternity UI's Timeline, without framer-motion.

## Themes

`src/index.css` holds the three themes (Midnight Teal, Graphite Amber, Paper Blue) as Tailwind tokens:
`bg-ground`, `bg-panel`, `border-line`, `text-ink`, `text-muted`, `bg-action`, `text-on-action`,
`bg-context`, `text-ok`, `text-warn`, `text-bad`. Switch with `<html data-theme="paper-blue">`;
the theme button (sun/moon icon) opens a menu and saves the choice in the browser.

## Components

- `src/components/ui/` — shadcn/ui-style `Button`, `Card`, `Input`, `Textarea`, `Label`, `Badge`, `Kbd`.
  They are plain files you own; to add more shadcn/ui components, run `npx shadcn@latest add <name>`
  and map its colours to the tokens above.
- `PageHero` (`src/components/marketing/page-hero.tsx`) gives every public page the same hero: grid background, eyebrow, title, subtitle.
- `BorderBeam` and `GridPattern` (`border-beam.tsx`) follow Magic UI's effects of the same name,
  rewritten with these tokens. They switch off when the user asks for reduced motion.
- Icons: `lucide-react` (GitHub mark is a local SVG).

## Still to wire up (marked TODO in the code)

- Contact form: POST to a backend route (for example `/api/v1/contact`).
- `/home`: replace `src/data/mock.ts` with `GET /api/v1/projects` and `GET /api/v1/me/feed`,
  and redirect to `/login` when `GET /api/v1/users/me` returns 401.
- Fill in `[PRICE]`, `[YOUR EMAIL]`, `[YOUR PHONE]`, `[OFFICE ADDRESS]` and the Terms/Privacy links.
- Plan limits in `src/data/plans.ts` are examples.
