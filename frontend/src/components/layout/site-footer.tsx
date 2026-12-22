import { Link } from "react-router-dom";
import { Logo } from "./logo";

const COLUMNS = [
  { title: "Product", links: [["Features", "/features"], ["How it works", "/how-it-works"], ["Pricing", "/pricing"]] },
  { title: "Company", links: [["Contact", "/contact"], ["Get started", "/get-started"], ["Sign in", "/login"]] },
  { title: "Legal", links: [["Terms [LINK]", "/"], ["Privacy [LINK]", "/"]] },
];

export function SiteFooter() {
  return (
    <footer className="border-t border-line">
      <div className="mx-auto grid max-w-6xl gap-10 px-4 py-12 sm:px-6 md:grid-cols-[1.5fr_repeat(3,1fr)]">
        <div className="space-y-3">
          <Logo />
          <p className="max-w-xs text-sm leading-relaxed text-muted">
            Give developers access to your code without giving them a copy of it.
          </p>
        </div>
        {COLUMNS.map((c) => (
          <div key={c.title}>
            <h3 className="text-sm font-semibold">{c.title}</h3>
            <ul className="mt-3 space-y-2">
              {c.links.map(([label, to]) => (
                <li key={label}>
                  <Link to={to} className="text-sm text-muted hover:text-ink">
                    {label}
                  </Link>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </div>
      <div className="border-t border-line py-5 text-center text-xs text-muted">© 2026 secureDev. All rights reserved.</div>
    </footer>
  );
}
