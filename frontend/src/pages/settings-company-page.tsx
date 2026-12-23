import { type FormEvent, useCallback, useState } from "react";
import { companyApi, type CompanyDetails, type CompanySettings } from "@/api/company";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { SettingsLayout } from "@/components/layout/settings-layout";
import { CompanyDetailsFields } from "@/components/settings/company-details-fields";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { SectionCard } from "@/components/ui/section-card";
import { COMPANY_COPY as copy } from "@/data/settings-copy";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

/** /settings/company (company.settings.manage): name and details; the sign-in short name is read-only. */
export function SettingsCompanyPage() {
  return (
    <SettingsLayout page="company" title={copy.title} subtitle={copy.subtitle} noAccess={copy.noAccess}>
      <CompanyContent />
    </SettingsLayout>
  );
}

function CompanyContent() {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => companyApi.get(signal), []));
  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
      {(company) => <CompanyForm company={company} />}
    </ResourceView>
  );
}

function CompanyForm({ company }: { company: CompanySettings }) {
  const { refresh } = useSignedIn();
  const [form, setForm] = useState<CompanyDetails>({ name: company.name, businessType: company.businessType ?? "",
    country: company.country ?? "", timeZone: company.timeZone ?? "", teamSize: company.teamSize ?? "" });
  const [saved, setSaved] = useState(false);
  const { run, pending, error } = useApiAction(companyApi.update);
  const complete = form.name.trim() && form.businessType && form.country && form.timeZone && form.teamSize;

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    if ((await run({ ...form, name: form.name.trim() })).ok) {
      setSaved(true);
      void refresh(); // the header shows the company's name
    }
  }

  return (
    <SectionCard title={copy.title}>
      <form onSubmit={submit} className="max-w-xl space-y-5" noValidate>
        <CompanyDetailsFields value={form} onChange={setForm} labels={copy.fields} afterName={
          <FormField id="slug" label={copy.slug.label} hint={copy.slug.hint}>
            <Input id="slug" value={company.slug} readOnly />
          </FormField>
        } />
        <ApiErrorNotice error={error} />
        {saved && <Notice tone="ok">{copy.saved}</Notice>}
        <Button type="submit" disabled={pending || !complete}>{pending ? copy.saving : copy.save}</Button>
      </form>
    </SectionCard>
  );
}
