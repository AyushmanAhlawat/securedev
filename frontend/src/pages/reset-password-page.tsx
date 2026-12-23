import { type FormEvent, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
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

const PASSWORD_MIN = 12;

/** The page the emailed link opens (…/reset-password?token=…): a new password, then sign in again. */
export function ResetPasswordPage() {
  const [token] = useState(() => new URLSearchParams(window.location.search).get("token") ?? "");
  const [, setSearchParams] = useSearchParams();
  const [password, setPassword] = useState("");
  const [done, setDone] = useState(false);
  const { run, pending, error } = useApiAction(authApi.resetPassword);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if ((await run(token, password)).ok) {
      setSearchParams({}, { replace: true }); // the used token leaves the address bar
      setDone(true);
    }
  }

  return (
    <AuthLayout title="Choose a new password">
      {done ? (
        <div className="space-y-6">
          <Notice tone="ok">{AUTH_MESSAGES.resetDone}</Notice>
          <Button asChild size="lg" className="w-full"><Link to={appConfig.routes.signIn}>Sign in</Link></Button>
        </div>
      ) : !token ? <Notice tone="bad">This link is incomplete. Ask for a new one.</Notice> : (
        <form onSubmit={submit} className="space-y-5" noValidate>
          <FormField id="password" label="New password" hint="12–128 characters. A passphrase works well.">
            <Input id="password" type="password" autoComplete="new-password" required maxLength={128} value={password}
                   onChange={(e) => setPassword(e.target.value)} />
          </FormField>
          <ApiErrorNotice error={error} />
          <Button type="submit" size="lg" className="w-full" disabled={pending || password.length < PASSWORD_MIN}>
            {pending ? "Saving…" : "Save the new password"}
          </Button>
        </form>
      )}
    </AuthLayout>
  );
}
