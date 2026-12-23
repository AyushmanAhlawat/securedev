import { useMemo, type ReactNode } from "react";
import type { CompanyDetails } from "@/api/company";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/select";
import { BUSINESS_TYPES, COUNTRY_CODES, TEAM_SIZES } from "@/data/company-options";

export type CompanyDetailsLabels = {
  name: string; businessType: string; country: string; teamSize: string; timeZone: string; choose: string;
};

/** The company's name and details (sign-up and Settings → Company); `afterName` holds e.g. the slug field. */
export function CompanyDetailsFields({ value, onChange, labels, afterName }: {
  value: CompanyDetails;
  onChange: (next: CompanyDetails) => void;
  labels: CompanyDetailsLabels;
  afterName?: ReactNode;
}) {
  const countries = useMemo(() => {
    const names = new Intl.DisplayNames(undefined, { type: "region" });
    return COUNTRY_CODES.map((code) => ({ value: code, label: names.of(code) ?? code }))
      .sort((a, b) => a.label.localeCompare(b.label));
  }, []);
  const timeZones = useMemo(() => Intl.supportedValuesOf("timeZone").map((zone) => ({ value: zone, label: zone })), []);
  return (
    <>
      <FormField id="name" label={labels.name}>
        <Input id="name" autoComplete="organization" required value={value.name}
               onChange={(e) => onChange({ ...value, name: e.target.value })} />
      </FormField>
      {afterName}
      <FormField id="businessType" label={labels.businessType}>
        <Select id="businessType" required options={BUSINESS_TYPES} placeholder={labels.choose} value={value.businessType}
                onChange={(e) => onChange({ ...value, businessType: e.target.value })} />
      </FormField>
      <div className="grid gap-5 sm:grid-cols-2">
        <FormField id="country" label={labels.country}>
          <Select id="country" required options={countries} placeholder={labels.choose} value={value.country}
                  onChange={(e) => onChange({ ...value, country: e.target.value })} />
        </FormField>
        <FormField id="teamSize" label={labels.teamSize}>
          <Select id="teamSize" required options={TEAM_SIZES} placeholder={labels.choose} value={value.teamSize}
                  onChange={(e) => onChange({ ...value, teamSize: e.target.value })} />
        </FormField>
      </div>
      <FormField id="timeZone" label={labels.timeZone}>
        <Select id="timeZone" required options={timeZones} value={value.timeZone}
                onChange={(e) => onChange({ ...value, timeZone: e.target.value })} />
      </FormField>
    </>
  );
}
