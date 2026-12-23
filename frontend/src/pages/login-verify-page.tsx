import { type FormEvent, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { authApi, type MfaMethod } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { appConfig } from "@/config";
import { AUTH_MESSAGES, MFA_METHODS } from "@/data/auth-copy";
import { signInTicket } from "@/lib/sign-in-ticket";
import { useApiAction } from "@/lib/use-api-action";
import { cn } from "@/lib/utils";

/** Sign-in, step 2: the authenticator code (or a backup: email code, recovery code) for the ticket from step 1. */
export function LoginVerifyPage() {
  const navigate = useNavigate();
  const [ticket] = useState(signInTicket.peek);
  const [methodId, setMethodId] = useState<MfaMethod>("totp");
  const [code, setCode] = useState("");
  const { run, pending, error } = useApiAction(authApi.completeMfa);
  const emailCode = useApiAction(authApi.sendLoginEmailCode);
  const [emailSent, setEmailSent] = useState(false);
  const method = MFA_METHODS.find((candidate) => candidate.id === methodId) ?? MFA_METHODS[0];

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
    const result = await run({ ticket, [methodId]: code.trim() });
    if (result.ok) {
      signInTicket.forget();
      navigate(appConfig.routes.home, { replace: true });
    }
  };

  return (
    <AuthLayout title="Check it's you" subtitle="Enter the code from your authenticator app.">
      <div className="mb-6 grid grid-cols-3 gap-1 rounded-lg border border-line bg-panel p-1" role="tablist">
        {MFA_METHODS.map((candidate) => (
          <button key={candidate.id} type="button" role="tab" aria-selected={candidate.id === methodId}
                  onClick={() => { setMethodId(candidate.id); setCode(""); }}
                  className={cn("rounded-md px-2 py-2 text-xs font-medium text-muted",
                    candidate.id === methodId && "bg-selected text-ink")}>
            {candidate.label}
          </button>
        ))}
      </div>
      <form onSubmit={submit} className="space-y-5" noValidate>
        <FormField id="code" label={method.field}>
          <Input id="code" autoComplete="one-time-code" inputMode={method.inputMode} maxLength={method.maxLength}
                 required value={code} onChange={(e) => setCode(e.target.value)} />
        </FormField>
        {methodId === "emailCode" && (
          <Button type="button" variant="outline" className="w-full" disabled={emailCode.pending}
                  onClick={async () => setEmailSent((await emailCode.run(ticket)).ok)}>
            {emailSent ? "Send another code" : "Email me a code"}
          </Button>
        )}
        {emailSent && !emailCode.error && <Notice tone="ok">A code is on its way to your email.</Notice>}
        <ApiErrorNotice error={error ?? emailCode.error} />
        <Button type="submit" size="lg" className="w-full" disabled={pending || !code.trim()}>
          {pending ? "Checking…" : "Sign in"}
        </Button>
      </form>
    </AuthLayout>
  );
}
