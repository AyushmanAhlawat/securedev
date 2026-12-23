import { type FormEvent, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { appConfig } from "@/config";
import { AUTH_MESSAGES } from "@/data/auth-copy";
import { signInTicket } from "@/lib/sign-in-ticket";
import { useApiAction } from "@/lib/use-api-action";

/** No authenticator yet: the code emailed to the account proves it is yours; then the authenticator set-up. */
export function LoginConfirmEmailPage() {
  const navigate = useNavigate();
  const [ticket] = useState(signInTicket.peek);
  const [code, setCode] = useState("");
  const [resent, setResent] = useState(false);
  const confirm = useApiAction(authApi.allowAuthenticatorSetup);
  const resend = useApiAction(authApi.sendLoginEmailCode);

  if (!ticket) {
    return (
      <AuthLayout title="Sign in again">
        <Notice tone="warn">{AUTH_MESSAGES.ticketMissing}</Notice>
        <Button asChild className="mt-6 w-full"><Link to={appConfig.routes.signIn}>Back to sign-in</Link></Button>
      </AuthLayout>
    );
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if ((await confirm.run(ticket, code.trim())).ok) {
      signInTicket.forget();
      navigate(appConfig.routes.signInAuthenticator, { replace: true });
    }
  };

  return (
    <AuthLayout title="Check your email" subtitle="Your account has no authenticator yet. We emailed you a 6-digit code first.">
      <form onSubmit={submit} className="space-y-5" noValidate>
        <FormField id="code" label="Code from the email" hint="It expires after 10 minutes.">
          <Input id="code" autoComplete="one-time-code" inputMode="numeric" maxLength={6} required value={code}
                 onChange={(e) => setCode(e.target.value)} />
        </FormField>
        <ApiErrorNotice error={confirm.error ?? resend.error} />
        {resent && !resend.error && <Notice tone="ok">A new code is on its way.</Notice>}
        <Button type="submit" size="lg" className="w-full" disabled={confirm.pending || code.trim().length !== 6}>
          {confirm.pending ? "Checking…" : "Continue"}
        </Button>
        <Button type="button" variant="ghost" className="w-full" disabled={resend.pending}
                onClick={async () => setResent((await resend.run(ticket)).ok)}>
          Send a new code
        </Button>
      </form>
    </AuthLayout>
  );
}
