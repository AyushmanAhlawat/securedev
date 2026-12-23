import { useEffect, useState, type FormEvent } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { invitesApi, type InviteLookup } from "@/api/invites";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AuthLayout } from "@/components/layout/auth-layout";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { LoadingState } from "@/components/ui/loading-state";
import { Notice } from "@/components/ui/notice";
import { appConfig } from "@/config";
import { INVITE_ACCEPT_COPY as copy } from "@/data/team-copy";
import { useApiAction } from "@/lib/use-api-action";

type LookupState = { kind: "checking" } | { kind: "ready"; invite: InviteLookup } | { kind: "failed"; failure: unknown };

/**
 * /invite/accept?token=…: what the invite is for → name and password → the authenticator (the sign-up page) →
 * Home. The token is sent only in request bodies; expired, used or withdrawn links get the server's clear message.
 */
export function InviteAcceptPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const token = searchParams.get("token") ?? "";
  const [state, setState] = useState<LookupState>({ kind: "checking" });
  const [name, setName] = useState("");
  const [password, setPassword] = useState("");
  const accept = useApiAction(invitesApi.accept);

  useEffect(() => {
    if (!token) return;
    let current = true;
    invitesApi.lookup(token)
      .then((invite) => { if (current) setState({ kind: "ready", invite }); })
      .catch((failure: unknown) => { if (current) setState({ kind: "failed", failure }); });
    return () => { current = false; };
  }, [token]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    const result = await accept.run(token, name.trim(), password);
    if (result.ok) navigate(appConfig.routes.inviteAuthenticator, { replace: true });
  }

  if (!token) {
    return (
      <AuthLayout title={copy.invalidTitle}>
        <Notice tone="bad">{copy.missingToken}</Notice>
      </AuthLayout>
    );
  }
  if (state.kind === "checking") return <LoadingState label={copy.checking} fullScreen />;
  if (state.kind === "failed") {
    return (
      <AuthLayout title={copy.invalidTitle}>
        <ApiErrorNotice error={state.failure} />
        <Button asChild variant="outline" className="mt-6"><Link to={appConfig.routes.signIn}>{copy.signIn}</Link></Button>
      </AuthLayout>
    );
  }
  const { invite } = state;
  return (
    <AuthLayout step={copy.acceptStep} title={copy.title(invite.companyName)}
                subtitle={copy.subtitle(invite.invitedByName, invite.roleName)}>
      <form onSubmit={submit} className="space-y-5" noValidate>
        <FormField id="invite-email" label={copy.emailLabel}>
          <Input id="invite-email" value={invite.email} readOnly />
        </FormField>
        <FormField id="invite-name" label={copy.nameLabel}>
          <Input id="invite-name" autoComplete="name" maxLength={100} required value={name}
                 onChange={(event) => setName(event.target.value)} />
        </FormField>
        <FormField id="invite-password" label={copy.passwordLabel} hint={copy.passwordHint}>
          <Input id="invite-password" type="password" autoComplete="new-password" required value={password}
                 onChange={(event) => setPassword(event.target.value)} />
        </FormField>
        <ApiErrorNotice error={accept.error} />
        <Button type="submit" size="lg" className="w-full" disabled={accept.pending || !name.trim() || !password}>
          {accept.pending ? copy.accepting : copy.accept}
        </Button>
      </form>
    </AuthLayout>
  );
}
