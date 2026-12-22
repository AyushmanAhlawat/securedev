import { type FormEvent, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { appConfig } from "@/config";
import { useApiAction } from "@/lib/use-api-action";

/** Sign-up, step 2 of 4: the 6-digit code from the email (10 minutes; resend after 60 s, enforced by the backend). */
export function VerifyEmailPage() {
  const navigate = useNavigate();
  const email = (useLocation().state as { email?: string } | null)?.email;
  const [code, setCode] = useState("");
  const verify = useApiAction(authApi.verifyEmail);
  const resend = useApiAction(authApi.resendEmailCode);
  const [resent, setResent] = useState(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    const result = await verify.run({ code: code.trim() });
    if (result.ok) navigate(appConfig.routes.companyDetails);
  }

  return (
    <AuthLayout step={{ current: 2, total: 4 }} title="Check your email"
                subtitle={email ? <>We sent a 6-digit code to <span className="text-ink">{email}</span>.</> : "We sent you a 6-digit code."}>
      <form onSubmit={submit} className="space-y-5" noValidate>
        <FormField id="code" label="Code" hint="It expires after 10 minutes.">
          <Input id="code" autoComplete="one-time-code" inputMode="numeric" maxLength={6} required value={code}
                 onChange={(e) => setCode(e.target.value)} />
        </FormField>
        <ApiErrorNotice error={verify.error ?? resend.error} />
        {resent && !resend.error && <Notice tone="ok">A new code is on its way.</Notice>}
        <Button type="submit" size="lg" className="w-full" disabled={verify.pending || code.trim().length !== 6}>
          {verify.pending ? "Checking…" : "Verify email"}
        </Button>
        <Button type="button" variant="ghost" className="w-full" disabled={resend.pending}
                onClick={async () => setResent((await resend.run()).ok)}>
          Send a new code
        </Button>
      </form>
    </AuthLayout>
  );
}
