import { type FormEvent, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/select";
import { appConfig } from "@/config";
import { BUSINESS_TYPES, COUNTRY_CODES, SLUG_RULES, TEAM_SIZES } from "@/data/company-options";
import { suggestSlug } from "@/lib/slug";
import { useApiAction } from "@/lib/use-api-action";

/** Sign-up, step 3 of 4: the company; its slug (typed at every sign-in) is suggested from the name and editable. */
export function CompanyDetailsPage() {
  const navigate = useNavigate();
  const [form, setForm] = useState({
    name: "", slug: "", businessType: "", country: "", teamSize: "",
    timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
  });
  const [slugEdited, setSlugEdited] = useState(false);
  const { run, pending, error } = useApiAction(authApi.createCompany);

  const countries = useMemo(() => {
    const names = new Intl.DisplayNames(undefined, { type: "region" });
    return COUNTRY_CODES.map((code) => ({ value: code, label: names.of(code) ?? code }))
      .sort((a, b) => a.label.localeCompare(b.label));
  }, []);
  const timeZones = useMemo(() => Intl.supportedValuesOf("timeZone").map((zone) => ({ value: zone, label: zone })), []);

  const slug = slugEdited ? form.slug : suggestSlug(form.name);
  const slugValid = slug.length >= SLUG_RULES.minLength && slug.length <= SLUG_RULES.maxLength
    && new RegExp(SLUG_RULES.pattern).test(slug);
  const complete = form.name.trim() && slugValid && form.businessType && form.country && form.timeZone && form.teamSize;

  async function submit(event: FormEvent) {
    event.preventDefault();
    const result = await run({ ...form, name: form.name.trim(), slug });
    if (result.ok) navigate(appConfig.routes.authenticator);
  }

  return (
    <AuthLayout step={{ current: 3, total: 4 }} title="Your company" subtitle="Your team signs in with the company's short name.">
      <form onSubmit={submit} className="space-y-5" noValidate>
        <FormField id="name" label="Company or business name">
          <Input id="name" autoComplete="organization" required value={form.name}
                 onChange={(e) => setForm({ ...form, name: e.target.value })} />
        </FormField>
        <FormField id="slug" label="Short name (for sign-in)"
                   hint={`${SLUG_RULES.minLength}–${SLUG_RULES.maxLength} characters: a–z, 0–9 and dashes.`}
                   error={slug && !slugValid ? "Use a–z, 0–9 and single dashes (not at the start or end)." : undefined}>
          <Input id="slug" required value={slug} aria-invalid={Boolean(slug) && !slugValid} maxLength={SLUG_RULES.maxLength}
                 onChange={(e) => { setSlugEdited(true); setForm({ ...form, slug: e.target.value.toLowerCase() }); }} />
        </FormField>
        <FormField id="businessType" label="Type of business">
          <Select id="businessType" required options={BUSINESS_TYPES} placeholder="Choose one" value={form.businessType}
                  onChange={(e) => setForm({ ...form, businessType: e.target.value })} />
        </FormField>
        <div className="grid gap-5 sm:grid-cols-2">
          <FormField id="country" label="Country">
            <Select id="country" required options={countries} placeholder="Choose" value={form.country}
                    onChange={(e) => setForm({ ...form, country: e.target.value })} />
          </FormField>
          <FormField id="teamSize" label="Team size">
            <Select id="teamSize" required options={TEAM_SIZES} placeholder="Choose" value={form.teamSize}
                    onChange={(e) => setForm({ ...form, teamSize: e.target.value })} />
          </FormField>
        </div>
        <FormField id="timeZone" label="Time zone">
          <Select id="timeZone" required options={timeZones} value={form.timeZone}
                  onChange={(e) => setForm({ ...form, timeZone: e.target.value })} />
        </FormField>
        <ApiErrorNotice error={error} />
        <Button type="submit" size="lg" className="w-full" disabled={pending || !complete}>
          {pending ? "Saving…" : "Continue"}
        </Button>
      </form>
    </AuthLayout>
  );
}
