// Choices for the company details step (values are what the backend stores).
export const BUSINESS_TYPES = [
  { value: "SOFTWARE_AGENCY", label: "Software agency" },
  { value: "PRODUCT_COMPANY", label: "Product company" },
  { value: "IT_SERVICES", label: "IT services" },
  { value: "FREELANCE", label: "Freelancer / solo" },
  { value: "EDUCATION", label: "Education" },
  { value: "OTHER", label: "Other" },
];

export const TEAM_SIZES = [
  { value: "1-5", label: "1–5 people" },
  { value: "6-20", label: "6–20 people" },
  { value: "21-50", label: "21–50 people" },
  { value: "51-200", label: "51–200 people" },
  { value: "201+", label: "More than 200" },
];

/** ISO 3166-1 alpha-2; names come from the browser (Intl.DisplayNames) in the user's language. */
export const COUNTRY_CODES = [
  "AE", "AR", "AU", "AT", "BD", "BE", "BR", "CA", "CH", "CL", "CN", "CO", "CZ", "DE", "DK", "EG", "ES", "FI", "FR",
  "GB", "GR", "HK", "ID", "IE", "IL", "IN", "IT", "JP", "KE", "KR", "LK", "MX", "MY", "NG", "NL", "NO", "NP", "NZ",
  "PH", "PK", "PL", "PT", "QA", "RO", "SA", "SE", "SG", "TH", "TR", "TW", "UA", "US", "VN", "ZA",
];

/** Slug rules (the backend checks them again, plus reserved words and uniqueness). */
export const SLUG_RULES = { minLength: 3, maxLength: 40, pattern: "^[a-z0-9]+(?:-[a-z0-9]+)*$" };
