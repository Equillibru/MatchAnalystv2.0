// App attestation with the Play Integrity API (standard requests).
//
// The app asks Play Integrity for a token bound to this exact request (requestHash, see requestHash() below) and sends it
// in the X-Integrity-Token header. The server asks Google to decode it and accepts the call only if:
//   * the token was made for this package and this request (no replay onto a different body or user),
//   * the APK is signed with one of YOUR certificates (a repackaged or cloned APK has a different one),
//   * the device passes MEETS_DEVICE_INTEGRITY (no emulator / hooked runtime),
//   * the token is fresh.
// Sideloading: a build installed outside Google Play gets appRecognitionVerdict UNRECOGNIZED_VERSION but Google still reports
// its certificate digest, so with ALLOW_SIDELOAD the certificate check alone decides (personal-use setup, no Play listing).

export interface IntegrityConfig {
  packageName: string;
  /** base64url (no padding) SHA-256 digests of the signing certificates you accept. */
  allowedCertDigests: string[];
  allowSideload: boolean;
  maxAgeMs: number;
}

export interface Verdict {
  ok: boolean;
  reason?: string;
}

// deno-lint-ignore no-explicit-any
type Payload = any;

const b64url = (bytes: Uint8Array) =>
  btoa(String.fromCharCode(...bytes)).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");

export const normDigest = (d: string) => d.trim().replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");

/** requestHash = base64url(SHA-256(userId + "\n" + raw request body)). The app computes the same before asking for a token. */
export async function requestHash(userId: string, rawBody: string): Promise<string> {
  const data = new TextEncoder().encode(`${userId}\n${rawBody}`);
  return b64url(new Uint8Array(await crypto.subtle.digest("SHA-256", data)));
}

/** Pure check of a decoded tokenPayloadExternal. Exported for tests. */
export function checkVerdict(p: Payload, cfg: IntegrityConfig, expectedHash: string, nowMs: number): Verdict {
  const req = p?.requestDetails;
  if (!req) return { ok: false, reason: "no requestDetails" };
  if (req.requestPackageName !== cfg.packageName) return { ok: false, reason: "wrong package" };
  if (req.requestHash !== expectedHash) return { ok: false, reason: "token not bound to this request" };
  const ts = Number(req.timestampMillis);
  if (!Number.isFinite(ts) || nowMs - ts > cfg.maxAgeMs || ts - nowMs > 60_000) return { ok: false, reason: "stale token" };

  const app = p?.appIntegrity;
  const rec = app?.appRecognitionVerdict;
  if (rec !== "PLAY_RECOGNIZED" && !(cfg.allowSideload && rec === "UNRECOGNIZED_VERSION")) {
    return { ok: false, reason: `app not recognised (${rec ?? "none"})` };
  }
  if (app?.packageName !== cfg.packageName) return { ok: false, reason: "wrong app package" };
  const allowed = new Set(cfg.allowedCertDigests.map(normDigest));
  const certs: string[] = Array.isArray(app?.certificateSha256Digest) ? app.certificateSha256Digest : [];
  if (allowed.size === 0 || !certs.some((c) => allowed.has(normDigest(c)))) return { ok: false, reason: "unknown signing certificate" };

  const dev: string[] = p?.deviceIntegrity?.deviceRecognitionVerdict ?? [];
  if (!dev.includes("MEETS_DEVICE_INTEGRITY")) return { ok: false, reason: "device integrity not met" };
  return { ok: true };
}

// ---- Google API access with a service account (no SDK: WebCrypto RS256 JWT -> OAuth access token) ----

interface ServiceAccount {
  client_email: string;
  private_key: string;
  token_uri?: string;
}

let cachedToken: { value: string; exp: number } | null = null;

function pemToPkcs8(pem: string): ArrayBuffer {
  const body = pem.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const bin = atob(body);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out.buffer;
}

async function accessToken(sa: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  if (cachedToken && cachedToken.exp - 60 > now) return cachedToken.value;
  const tokenUri = sa.token_uri ?? "https://oauth2.googleapis.com/token";
  const enc = (o: unknown) => b64url(new TextEncoder().encode(JSON.stringify(o)));
  const unsigned = `${enc({ alg: "RS256", typ: "JWT" })}.${enc({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/playintegrity",
    aud: tokenUri,
    iat: now,
    exp: now + 3600,
  })}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToPkcs8(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned)));
  const res = await fetch(tokenUri, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: `${unsigned}.${b64url(sig)}`,
    }),
  });
  if (!res.ok) throw new Error(`google oauth ${res.status}`);
  const j = await res.json();
  cachedToken = { value: j.access_token, exp: now + Number(j.expires_in ?? 3600) };
  return cachedToken.value;
}

/** Asks Google to decode the token. Throws on transport errors; returns the tokenPayloadExternal. */
export async function decodeToken(token: string, packageName: string, sa: ServiceAccount): Promise<Payload> {
  const res = await fetch(
    `https://playintegrity.googleapis.com/v1/${encodeURIComponent(packageName)}:decodeIntegrityToken`,
    {
      method: "POST",
      headers: { authorization: `Bearer ${await accessToken(sa)}`, "content-type": "application/json" },
      body: JSON.stringify({ integrity_token: token }),
    },
  );
  if (!res.ok) throw new Error(`decodeIntegrityToken ${res.status}`);
  return (await res.json()).tokenPayloadExternal;
}
