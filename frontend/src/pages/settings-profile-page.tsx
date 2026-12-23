import { type FormEvent, useCallback, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { profileApi, type Profile } from "@/api/profile";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { SettingsLayout } from "@/components/layout/settings-layout";
import { AuthenticatorCodeDialog } from "@/components/settings/authenticator-code-dialog";
import { RecoveryCodesDialog } from "@/components/settings/recovery-codes-dialog";
import { SessionsList } from "@/components/settings/sessions-list";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { SectionCard } from "@/components/ui/section-card";
import { PROFILE_COPY as copy } from "@/data/settings-copy";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

/** /settings/profile: every member's own name, password, sessions, GitHub identity and recovery codes. */
export function SettingsProfilePage() {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => profileApi.get(signal), []));
  return (
    <SettingsLayout page="profile" title={copy.title} subtitle={copy.subtitle} noAccess="">
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
        {(profile) => <ProfileContent profile={profile} reload={reload} />}
      </ResourceView>
    </SettingsLayout>
  );
}

function ProfileContent({ profile, reload }: { profile: Profile; reload: () => void }) {
  return (
    <div className="grid gap-5 lg:grid-cols-2">
      <NameCard profile={profile} />
      <PasswordCard />
      <div className="lg:col-span-2"><SectionCard title={copy.sessions.title}><SessionsList /></SectionCard></div>
      <GithubCard profile={profile} reload={reload} />
      <AuthenticatorCard profile={profile} reload={reload} />
    </div>
  );
}

function NameCard({ profile }: { profile: Profile }) {
  const { refresh } = useSignedIn();
  const [name, setName] = useState(profile.displayName ?? "");
  const [saved, setSaved] = useState(false);
  const { run, pending, error } = useApiAction(profileApi.rename);
  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    if ((await run(name)).ok) {
      setSaved(true);
      void refresh();
    }
  }
  return (
    <SectionCard title={copy.name.title}>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <FormField id="displayName" label={copy.name.label} hint={copy.name.hint}>
          <Input id="displayName" autoComplete="name" maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />
        </FormField>
        <FormField id="email" label={copy.email.label} hint={copy.email.hint}>
          <Input id="email" value={profile.email ?? ""} readOnly />
        </FormField>
        <ApiErrorNotice error={error} />
        {saved && <Notice tone="ok">{copy.name.saved}</Notice>}
        <Button type="submit" disabled={pending || !name.trim()}>{pending ? copy.name.saving : copy.name.save}</Button>
      </form>
    </SectionCard>
  );
}

function PasswordCard() {
  const [form, setForm] = useState({ current: "", next: "" });
  const [done, setDone] = useState<string | null>(null);
  const { run, pending, error } = useApiAction(profileApi.changePassword);
  async function submit(event: FormEvent) {
    event.preventDefault();
    setDone(null);
    const result = await run(form.current, form.next);
    if (result.ok) {
      setForm({ current: "", next: "" });
      setDone(copy.password.done(result.value.endedSessions));
    }
  }
  return (
    <SectionCard title={copy.password.title}>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <FormField id="currentPassword" label={copy.password.current}>
          <Input id="currentPassword" type="password" autoComplete="current-password" value={form.current}
                 onChange={(e) => setForm({ ...form, current: e.target.value })} />
        </FormField>
        <FormField id="newPassword" label={copy.password.next} hint={copy.password.hint}>
          <Input id="newPassword" type="password" autoComplete="new-password" value={form.next}
                 onChange={(e) => setForm({ ...form, next: e.target.value })} />
        </FormField>
        <ApiErrorNotice error={error} />
        {done && <Notice tone="ok">{done}</Notice>}
        <Button type="submit" disabled={pending || !form.current || !form.next}>
          {pending ? copy.password.saving : copy.password.save}
        </Button>
      </form>
    </SectionCard>
  );
}

function GithubCard({ profile, reload }: { profile: Profile; reload: () => void }) {
  const [searchParams] = useSearchParams();
  const result = copy.github.results[searchParams.get("github") ?? ""];
  const { run, pending, error } = useApiAction(profileApi.startGithubLink);
  const unlink = useApiAction(profileApi.unlinkGithub);
  const [unlinking, setUnlinking] = useState(false);
  const [unlinked, setUnlinked] = useState(false);
  async function link() {
    const started = await run();
    if (started.ok) window.location.assign(started.value.authorizeUrl);
  }
  async function confirmUnlink(code: string) {
    if ((await unlink.run(code)).ok) {
      setUnlinking(false);
      setUnlinked(true);
      reload();
    }
  }
  return (
    <SectionCard title={copy.github.title}>
      {result && !unlinked && <Notice tone={result.tone}>{result.text}</Notice>}
      {unlinked && <Notice tone="ok">{copy.github.unlinked}</Notice>}
      <p className="text-sm">{profile.githubLogin ? copy.github.linkedAs(profile.githubLogin) : copy.github.notLinked}</p>
      <ApiErrorNotice error={error} />
      <div className="flex flex-wrap gap-3">
        <Button variant="outline" disabled={pending} onClick={link}>
          {profile.githubLogin ? copy.github.relink : copy.github.link}
        </Button>
        {profile.githubLogin && profile.authenticatorConfirmed && (
          <Button variant="ghost" onClick={() => setUnlinking(true)}>{copy.github.unlink}</Button>
        )}
      </div>
      <AuthenticatorCodeDialog open={unlinking} title={copy.github.unlinkTitle} body={copy.github.unlinkBody}
                               codeLabel={copy.authenticator.code} confirmLabel={copy.github.unlink}
                               pendingLabel={copy.github.unlinking} cancelLabel={copy.cancel} pending={unlink.pending}
                               error={unlink.error} onConfirm={confirmUnlink} onCancel={() => setUnlinking(false)} />
    </SectionCard>
  );
}

function AuthenticatorCard({ profile, reload }: { profile: Profile; reload: () => void }) {
  const [code, setCode] = useState("");
  const [codes, setCodes] = useState<string[] | null>(null);
  const { run, pending, error } = useApiAction(profileApi.regenerateRecoveryCodes);
  async function submit(event: FormEvent) {
    event.preventDefault();
    const result = await run(code.trim());
    if (result.ok) {
      setCode("");
      setCodes(result.value.recoveryCodes);
    }
  }
  if (!profile.authenticatorConfirmed) {
    return <SectionCard title={copy.authenticator.title}><p className="text-sm">{copy.authenticator.notSet}</p></SectionCard>;
  }
  return (
    <SectionCard title={copy.authenticator.title}>
      <p className="text-sm">{copy.authenticator.active} {copy.authenticator.codesLeft(profile.recoveryCodesLeft)}</p>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <FormField id="authenticatorCode" label={copy.authenticator.code} hint={copy.authenticator.regenerateHint}>
          <Input id="authenticatorCode" inputMode="numeric" autoComplete="one-time-code" maxLength={6} value={code}
                 onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))} />
        </FormField>
        <ApiErrorNotice error={error} />
        <Button type="submit" variant="outline" disabled={pending || code.length !== 6}>
          {pending ? copy.authenticator.regenerating : copy.authenticator.regenerate}
        </Button>
      </form>
      <RecoveryCodesDialog codes={codes} onClose={() => { setCodes(null); reload(); }} />
    </SectionCard>
  );
}
