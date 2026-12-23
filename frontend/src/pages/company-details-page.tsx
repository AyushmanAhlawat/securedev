import { type FormEvent, useState } from "react";
import { useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { appConfig } from "@/config";
import { CompanyDetailsFields } from "@/components/settings/company-details-fields";
import { SLUG_RULES } from "@/data/company-options";
import { COMPANY_COPY } from "@/data/settings-copy";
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
        <CompanyDetailsFields value={form} onChange={(next) => setForm({ ...form, ...next })} labels={COMPANY_COPY.fields}
                              afterName={
          <FormField id="slug" label="Short name (for sign-in)"
                     hint={`${SLUG_RULES.minLength}–${SLUG_RULES.maxLength} characters: a–z, 0–9 and dashes.`}
                     error={slug && !slugValid ? "Use a–z, 0–9 and single dashes (not at the start or end)." : undefined}>
            <Input id="slug" required value={slug} aria-invalid={Boolean(slug) && !slugValid} maxLength={SLUG_RULES.maxLength}
                   onChange={(e) => { setSlugEdited(true); setForm({ ...form, slug: e.target.value.toLowerCase() }); }} />
          </FormField>
        } />
        <ApiErrorNotice error={error} />
        <Button type="submit" size="lg" className="w-full" disabled={pending || !complete}>
          {pending ? "Saving…" : "Continue"}
        </Button>
      </form>
    </AuthLayout>
  );
}
