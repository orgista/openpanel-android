// PIN hashing from the retired web UI (adminAuth.ts): PBKDF2-HMAC-SHA256, 210,000 rounds, matching NativePinCrypto.

const PBKDF2_ITERATIONS = 210_000;

function toHex(bytes: Uint8Array): string {
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export function randomSaltHex(): string {
  const salt = new Uint8Array(16);
  crypto.getRandomValues(salt);
  return toHex(salt);
}

export async function deriveHash(input: string, saltHex: string): Promise<string> {
  const salt = Uint8Array.from(
    saltHex.match(/.{1,2}/g)?.map((h) => parseInt(h, 16)) ?? []
  );
  const keyMaterial = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(input),
    "PBKDF2",
    false,
    ["deriveBits"]
  );
  const bits = await crypto.subtle.deriveBits(
    { name: "PBKDF2", salt, iterations: PBKDF2_ITERATIONS, hash: "SHA-256" },
    keyMaterial,
    256
  );
  return toHex(new Uint8Array(bits));
}
