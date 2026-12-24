/** The cipher Tellora uses between the devices, run here in the browser. */
let key: Promise<CryptoKey> | undefined

export type Sealed = { hex: string; opened: string }

/** False on plain http, where browsers don't offer Web Crypto. */
export const canEncrypt = () => Boolean(globalThis.crypto?.subtle)

/** Encrypts a message with AES-256-GCM, then decrypts it again. */
export async function seal(message: string): Promise<Sealed> {
  key ??= crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, false, [
    "encrypt",
    "decrypt",
  ])
  const secret = await key
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const data = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv },
    secret,
    new TextEncoder().encode(message)
  )
  const opened = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv },
    secret,
    data
  )
  return {
    hex: [...iv, ...new Uint8Array(data)]
      .map((byte) => byte.toString(16).padStart(2, "0"))
      .join(" "),
    opened: new TextDecoder().decode(opened),
  }
}
