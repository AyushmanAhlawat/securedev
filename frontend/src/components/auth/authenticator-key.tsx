import { useEffect, useState } from "react";
import QRCode from "qrcode";
import { Notice } from "@/components/ui/notice";

/** The setup key from an otpauth:// URI, grouped for typing into an authenticator app. */
function setupKeyOf(otpauthUri: string): string | null {
  try {
    const secret = new URL(otpauthUri).searchParams.get("secret");
    return secret ? secret.replace(/(.{4})/g, "$1 ").trim() : null;
  } catch {
    return null;
  }
}

/**
 * Adds SecureDev to an authenticator app: a QR code drawn here in the browser (the URI is never sent anywhere), and
 * the setup key for typing it in. Nothing is stored: the URI lives in this page's memory only.
 */
export function AuthenticatorKey({ otpauthUri }: { otpauthUri: string }) {
  const setupKey = setupKeyOf(otpauthUri);
  const [qrImage, setQrImage] = useState<string | null>(null);

  useEffect(() => {
    let current = true;
    // Black on white (the library's default): what every authenticator app scans reliably, in every theme.
    QRCode.toDataURL(otpauthUri, { errorCorrectionLevel: "M", margin: 2, width: 208 })
      .then((dataUrl) => { if (current) setQrImage(dataUrl); })
      .catch(() => { if (current) setQrImage(null); });
    return () => { current = false; };
  }, [otpauthUri]);

  if (!setupKey) return <Notice tone="bad">The setup key could not be read. Start the step again.</Notice>;
  return (
    <div className="space-y-4 rounded-xl border border-line bg-panel p-4">
      <p className="text-sm text-muted">Scan this with your authenticator app:</p>
      {qrImage && <img src={qrImage} width={208} height={208} alt="QR code for your authenticator app" className="mx-auto rounded-lg" />}
      <p className="text-sm text-muted">Can't scan it? Choose “Enter a setup key” and type:</p>
      <p className="select-all break-all font-mono text-base tracking-wider text-ink">{setupKey}</p>
      <p className="text-xs text-muted">Time-based, 6 digits, 30 seconds.</p>
    </div>
  );
}
