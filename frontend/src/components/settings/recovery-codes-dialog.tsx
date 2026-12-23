import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { PROFILE_COPY } from "@/data/settings-copy";

const copy = PROFILE_COPY.authenticator;

/** New recovery codes, shown once; closing forgets them. */
export function RecoveryCodesDialog({ codes, onClose }: { codes: string[] | null; onClose: () => void }) {
  const [copied, setCopied] = useState(false);
  return (
    <Dialog open={codes !== null} title={copy.newCodesTitle} onClose={() => { setCopied(false); onClose(); }} closeLabel={copy.close}
            footer={
              <>
                <Button variant="outline" onClick={async () => {
                  await navigator.clipboard?.writeText((codes ?? []).join("\n"));
                  setCopied(true);
                }}>{copied ? copy.copied : copy.copy}</Button>
                <Button onClick={() => { setCopied(false); onClose(); }}>{copy.done}</Button>
              </>
            }>
      <p className="text-sm text-muted">{copy.newCodesBody}</p>
      <ul aria-label={copy.newCodesTitle} className="mt-4 grid grid-cols-2 gap-2 font-mono text-sm">
        {(codes ?? []).map((code) => <li key={code} className="rounded-md border border-line px-3 py-2">{code}</li>)}
      </ul>
    </Dialog>
  );
}
