import { type FormEvent, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { LegacyGithubLink } from "@/components/auth/legacy-github-link";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { appConfig } from "@/config";
import { signInTicket } from "@/lib/sign-in-ticket";
import { useApiAction } from "@/lib/use-api-action";

/** Sign-in, step 1: company + email + password (one error text for any wrong part, from the backend). */
export function LoginPage() {
  const navigate = useNavigate();
  const [form, setForm] = useState({ slug: "", email: "", password: "" });
  const { run, pending, error } = useApiAction(authApi.signIn);

  async function submit(event: FormEvent) {
    event.preventDefault();
    const result = await run({ ...form, slug: form.slug.trim().toLowerCase(), email: form.email.trim() });
    if (!result.ok) return;
    signInTicket.keep(result.value.ticket);
    // No authenticator yet: the emailed code first, then the set-up (the password alone never enrols one).
    navigate(result.value.authenticatorSetupRequired ? appConfig.routes.signInConfirmEmail : appConfig.routes.signInVerify);
  }

  return (
    <AuthLayout
      title="Welcome back"
      subtitle="Sign in to your company's SecureDev."
      footer={
        <div className="space-y-6">
          <LegacyGithubLink />
          <p className="text-sm text-muted">
            New to SecureDev? <Link to={appConfig.routes.signUp} className="font-medium text-action hover:underline">Create a company account</Link>.
            Joining a team? Use the invite link from your email.
          </p>
        </div>
      }
    >
      <form onSubmit={submit} className="space-y-5" noValidate>
        <FormField id="slug" label="Company" hint="The short company name you chose, e.g. acme-labs.">
          <Input id="slug" autoComplete="organization" required value={form.slug}
                 onChange={(e) => setForm({ ...form, slug: e.target.value })} />
        </FormField>
        <FormField id="email" label="Email">
          <Input id="email" type="email" autoComplete="username" required value={form.email}
                 onChange={(e) => setForm({ ...form, email: e.target.value })} />
        </FormField>
        <FormField id="password" label="Password"
                   hint={<Link to={appConfig.routes.forgotPassword} className="text-action hover:underline">Forgot your password?</Link>}>
          <Input id="password" type="password" autoComplete="current-password" required value={form.password}
                 onChange={(e) => setForm({ ...form, password: e.target.value })} />
        </FormField>
        <ApiErrorNotice error={error} />
        <Button type="submit" size="lg" className="w-full" disabled={pending}>{pending ? "Signing in…" : "Continue"}</Button>
      </form>
    </AuthLayout>
  );
}
