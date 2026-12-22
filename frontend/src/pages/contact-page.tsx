import { useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { CircleCheck, Mail, MapPin, Phone, Users } from "lucide-react";
import { PageHero } from "@/components/marketing/page-hero";
import { GridPattern } from "@/components/ui/border-beam";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { FieldError, Input, Label, Textarea } from "@/components/ui/input";

type Errors = Partial<Record<"name" | "email" | "message", string>>;

function validate(data: FormData): Errors {
  const errors: Errors = {};
  if (!String(data.get("name") ?? "").trim()) errors.name = "Enter your name.";
  const email = String(data.get("email") ?? "").trim();
  if (!email) errors.email = "Enter your work email.";
  else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) errors.email = "Enter a valid email, like name@company.com.";
  if (String(data.get("message") ?? "").trim().length < 10) errors.message = "Tell us a little more (at least 10 characters).";
  return errors;
}

const CONTACTS = [
  { icon: Mail, label: "Email", value: "[YOUR EMAIL]" },
  { icon: Phone, label: "Phone", value: "[YOUR PHONE]" },
  { icon: MapPin, label: "Office", value: "[OFFICE ADDRESS]" },
];

export function ContactPage() {
  const [errors, setErrors] = useState<Errors>({});
  const [sent, setSent] = useState(false);

  function onSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const found = validate(data);
    setErrors(found);
    if (Object.keys(found).length > 0) return;
    // TODO: POST to the backend, e.g. fetch("/api/v1/contact", { method: "POST", body: JSON.stringify(Object.fromEntries(data)) })
    setSent(true);
  }

  const clear = (field: keyof Errors) => () => errors[field] && setErrors((x) => ({ ...x, [field]: undefined }));

  return (
    <>
    <PageHero
      eyebrow="Contact"
      title={<>Talk to the <span className="text-action">secureDev team</span></>}
      subtitle="Questions about setup, pricing or running secureDev on your own servers? Send a message and we'll reply within one working day."
    />
    <section className="mx-auto grid max-w-6xl gap-12 px-4 py-20 sm:px-6 lg:grid-cols-[1fr_1.4fr]">
      <div>
        <h2 className="text-2xl font-bold tracking-tight">Other ways to reach us</h2>
        <ul className="mt-8 space-y-5">
          {CONTACTS.map((c) => (
            <li key={c.label} className="flex items-start gap-4">
              <span className="grid size-10 shrink-0 place-items-center rounded-lg bg-action/10 text-action">
                <c.icon className="size-5" aria-hidden="true" />
              </span>
              <div>
                <p className="text-sm text-muted">{c.label}</p>
                <p className="font-medium">{c.value}</p>
              </div>
            </li>
          ))}
        </ul>
      </div>

      <Card>
        <CardContent className="p-6 sm:p-8">
          {sent ? (
            <div role="status" className="flex flex-col items-center py-12 text-center">
              <CircleCheck className="size-12 text-ok" aria-hidden="true" />
              <h2 className="mt-4 text-xl font-semibold">Message sent</h2>
              <p className="mt-2 text-muted">Thanks. We'll get back to you at the email you gave us.</p>
              <Button variant="outline" className="mt-6" onClick={() => setSent(false)}>
                Send another message
              </Button>
            </div>
          ) : (
            <form noValidate onSubmit={onSubmit} className="grid gap-5 sm:grid-cols-2">
              <div className="space-y-2">
                <Label htmlFor="name">Name</Label>
                <Input id="name" name="name" autoComplete="name" aria-invalid={!!errors.name} aria-describedby="name-error" onInput={clear("name")} />
                <div id="name-error"><FieldError>{errors.name}</FieldError></div>
              </div>
              <div className="space-y-2">
                <Label htmlFor="email">Work email</Label>
                <Input id="email" name="email" type="email" autoComplete="email" aria-invalid={!!errors.email} aria-describedby="email-error" onInput={clear("email")} />
                <div id="email-error"><FieldError>{errors.email}</FieldError></div>
              </div>
              <div className="space-y-2">
                <Label htmlFor="company">Company <span className="text-muted">(optional)</span></Label>
                <Input id="company" name="company" autoComplete="organization" />
              </div>
              <div className="space-y-2">
                <Label htmlFor="team">Team size</Label>
                <select id="team" name="team" defaultValue="1-5" className="h-11 w-full rounded-lg border border-line bg-ground px-3 text-sm text-ink focus:border-action focus:outline-none">
                  <option value="1-5">1 to 5 developers</option>
                  <option value="6-25">6 to 25 developers</option>
                  <option value="26+">More than 25</option>
                </select>
              </div>
              <div className="space-y-2 sm:col-span-2">
                <Label htmlFor="message">How can we help?</Label>
                <Textarea id="message" name="message" aria-invalid={!!errors.message} aria-describedby="message-error" onInput={clear("message")} />
                <div id="message-error"><FieldError>{errors.message}</FieldError></div>
              </div>
              <div className="flex flex-wrap items-center gap-4 sm:col-span-2">
                <Button type="submit" size="lg">Send message</Button>
                <p className="text-xs text-muted">We only use your details to reply to you.</p>
              </div>
            </form>
          )}
        </CardContent>
      </Card>
    </section>

    <section aria-labelledby="community" className="mx-auto max-w-6xl px-4 pb-20 sm:px-6">
      <div className="relative overflow-hidden rounded-3xl border border-line bg-panel px-6 py-14 text-center sm:px-12">
        <GridPattern />
        <div className="relative">
          <span className="mx-auto grid size-14 place-items-center rounded-2xl bg-context/15 text-context">
            <Users className="size-7" aria-hidden="true" />
          </span>
          <h2 id="community" className="mt-6 text-3xl font-bold tracking-tight sm:text-4xl">Join the secureDev community</h2>
          <p className="mx-auto mt-4 max-w-xl text-muted">
            Be one of the first teams to share code safely. Tell us what you need, shape what we build next, and get product updates as they ship.
          </p>
          <div className="mt-8 flex flex-wrap justify-center gap-3">
            <Button asChild size="lg"><Link to="/get-started">Get started</Link></Button>
            <Button asChild size="lg" variant="outline"><a href="#">Join the community [LINK]</a></Button>
          </div>
        </div>
      </div>
    </section>
    </>
  );
}
