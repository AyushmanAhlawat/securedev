import { type FormEvent, useState } from "react";
import { Link } from "react-router-dom";
import { authApi } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { appConfig } from "@/config";
import { AUTH_MESSAGES } from "@/data/auth-copy";
import { useApiAction } from "@/lib/use-api-action";

/** Asks for a reset link; the answer is the same whether or not the account exists. */
export function ForgotPasswordPage() {
  const [form, setForm] = useState({ slug: "", email: "" });
  const [sent, setSent] = useState(false);
  const { run, pending, error } = useApiAction(authApi.forgotPassword);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSent((await run(form.slug.trim().toLowerCase(), form.email.trim())).ok);
  }

  return (
    <AuthLayout title="Reset your password" subtitle="We'll email you a link to choose a new one."
                footer={<Link to={appConfig.routes.signIn} className="text-sm text-action hover:underline">Back to sign-in</Link>}>
      {sent ? <Notice tone="ok">{AUTH_MESSAGES.resetSent}</Notice> : (
        <form onSubmit={submit} className="space-y-5" noValidate>
          <FormField id="slug" label="Company">
            <Input id="slug" autoComplete="organization" required value={form.slug}
                   onChange={(e) => setForm({ ...form, slug: e.target.value })} />
          </FormField>
          <FormField id="email" label="Email">
            <Input id="email" type="email" autoComplete="username" required value={form.email}
                   onChange={(e) => setForm({ ...form, email: e.target.value })} />
          </FormField>
          <ApiErrorNotice error={error} />
          <Button type="submit" size="lg" className="w-full" disabled={pending || !form.slug.trim() || !form.email.trim()}>
            {pending ? "Sending…" : "Send the link"}
          </Button>
        </form>
      )}
    </AuthLayout>
  );
}
