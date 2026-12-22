import { SLUG_RULES } from "@/data/company-options";

/** "Acme Labs, Inc." → "acme-labs-inc": lower case, a–z 0–9, single dashes, at most the slug length. */
export function suggestSlug(companyName: string): string {
  return companyName
    .normalize("NFKD").replace(/[̀-ͯ]/g, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, SLUG_RULES.maxLength)
    .replace(/-+$/g, "");
}
