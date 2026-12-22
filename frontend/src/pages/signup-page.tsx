import { type FormEvent, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { appConfig } from "@/config";
import { useApiAction } from "@/lib/use-api-action";

const PASSWORD_LENGTH = { min: 12, max: 128 };

/** Sign-up, step 1 of 4: name, email, password (the backend sends an email code). */
export function SignUpPage() {
  const navigate = useNavigate();
  const [form, setForm] = useState({ name: "", email: "", password: "" });
  const { run, pending, error } = useApiAction(authApi.signUp);
  const passwordTooShort = form.password.length > 0 && form.password.length < PASSWORD_LENGTH.min;

  async function submit(event: FormEvent) {
    event.preventDefault();
    const result = await run({ name: form.name.trim(), email: form.email.trim(), password: form.password });
    if (result.ok) navigate(appConfig.routes.verifyEmail, { state: { email: form.email.trim() } });
  }

  return (
    <AuthLayout
      step={{ current: 1, total: 4 }}
      title="Create your company account"
      subtitle="You'll be the owner. You can invite your team afterwards."
      footer={<p className="text-sm text-muted">Already have an account? <Link to={appConfig.routes.signIn} className="font-medium text-action hover:underline">Sign in</Link>.</p>}
    >
      <form onSubmit={submit} className="space-y-5" noValidate>
        <FormField id="name" label="Your name">
          <Input id="name" autoComplete="name" required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
        </FormField>
        <FormField id="email" label="Work email">
          <Input id="email" type="email" autoComplete="email" required value={form.email}
                 onChange={(e) => setForm({ ...form, email: e.target.value })} />
        </FormField>
        <FormField id="password" label="Password"
                   hint={`${PASSWORD_LENGTH.min}–${PASSWORD_LENGTH.max} characters. A passphrase works well.`}
                   error={passwordTooShort ? `At least ${PASSWORD_LENGTH.min} characters.` : undefined}>
          <Input id="password" type="password" autoComplete="new-password" required maxLength={PASSWORD_LENGTH.max}
                 aria-invalid={passwordTooShort} value={form.password}
                 onChange={(e) => setForm({ ...form, password: e.target.value })} />
        </FormField>
        <ApiErrorNotice error={error} />
        <Button type="submit" size="lg" className="w-full"
                disabled={pending || !form.name.trim() || !form.email.trim() || form.password.length < PASSWORD_LENGTH.min}>
          {pending ? "Creating…" : "Continue"}
        </Button>
      </form>
    </AuthLayout>
  );
}
