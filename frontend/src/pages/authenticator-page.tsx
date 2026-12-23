import { type FormEvent, useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { authApi, type TotpConfirmed, type TotpEnrolment } from "@/api/auth";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthenticatorKey } from "@/components/auth/authenticator-key";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { appConfig } from "@/config";
import { useApiAction } from "@/lib/use-api-action";

/**
 * Sign-up, step 4 of 4: add SecureDev to an authenticator app, confirm one code, then the recovery codes — shown
 * once, kept only in this page's memory (never stored), gone when the user continues.
 */
export function AuthenticatorPage({ step }: { step?: { current: number; total: number } }) {
  const navigate = useNavigate();
  const enrol = useApiAction(authApi.enrolTotp);
  const confirm = useApiAction(authApi.confirmTotp);
  const [enrolment, setEnrolment] = useState<TotpEnrolment | null>(null);
  const [confirmed, setConfirmed] = useState<TotpConfirmed | null>(null);
  const [code, setCode] = useState("");
  const [savedCodes, setSavedCodes] = useState(false);
  const runEnrol = enrol.run;
  // Asked once per page, also when React StrictMode runs effects twice in development (the server would show the
  // same pending key anyway; one request is simply cleaner).
  const enrolStarted = useRef(false);

  useEffect(() => {
    if (enrolStarted.current) return;
    enrolStarted.current = true;
    runEnrol().then((result) => { if (result.ok) setEnrolment(result.value); });
  }, [runEnrol]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    const result = await confirm.run(code.trim());
    if (result.ok) setConfirmed(result.value);
  }

  if (confirmed) {
    return (
      <AuthLayout step={step} title="Save your recovery codes"
                  subtitle="Each code works once if you lose your phone. They are shown only now.">
        <ul className="grid grid-cols-2 gap-2 rounded-xl border border-line bg-panel p-4 font-mono text-sm">
          {confirmed.recoveryCodes.map((recoveryCode) => <li key={recoveryCode} className="select-all">{recoveryCode}</li>)}
        </ul>
        <label className="mt-6 flex items-center gap-3 text-sm">
          <input type="checkbox" checked={savedCodes} onChange={(e) => setSavedCodes(e.target.checked)} />
          I saved these codes somewhere safe.
        </label>
        <Button size="lg" className="mt-6 w-full" disabled={!savedCodes}
                onClick={() => { setConfirmed(null); navigate(appConfig.routes.home, { replace: true }); }}>
          Go to SecureDev
        </Button>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout step={step} title="Set up your authenticator"
                subtitle="Every sign-in asks for a code from this app.">
      {enrol.pending && <p className="text-sm text-muted">Preparing your setup key…</p>}
      <ApiErrorNotice error={enrol.error} />
      {enrolment && (
        <form onSubmit={submit} className="space-y-5" noValidate>
          <AuthenticatorKey otpauthUri={enrolment.otpauthUri} />
          <FormField id="code" label="Code from the app">
            <Input id="code" autoComplete="one-time-code" inputMode="numeric" maxLength={6} required value={code}
                   onChange={(e) => setCode(e.target.value)} />
          </FormField>
          <ApiErrorNotice error={confirm.error} />
          <Button type="submit" size="lg" className="w-full" disabled={confirm.pending || code.trim().length !== 6}>
            {confirm.pending ? "Checking…" : "Confirm"}
          </Button>
        </form>
      )}
      {!enrolment && !enrol.pending && !enrol.error && <Notice>Waiting for the setup key…</Notice>}
    </AuthLayout>
  );
}
