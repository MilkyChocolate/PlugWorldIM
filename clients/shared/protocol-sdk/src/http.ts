import { WireFailure } from "./send/wire.js";

export const MAX_RESPONSE = 6 * 1024 * 1024;
export const isTransport = (error: unknown) => error instanceof TypeError || error instanceof DOMException;

export function origin(endpoint: string, token: string): string {
  let url: URL;
  try {
    url = new URL(endpoint);
  } catch (error) {
    if (error instanceof TypeError) throw new WireFailure();
    throw error;
  }
  if (
    url.protocol !== "https:" ||
    url.username ||
    url.password ||
    url.pathname !== "/" ||
    /[?#]/.test(endpoint) ||
    !token ||
    /\s/.test(token)
  )
    throw new WireFailure();
  return url.origin;
}

// Bound the stream before parsing. Invalid UTF-8 must never become replacement characters in storage.
export async function readJson(response: Response): Promise<string> {
  if (
    response.redirected ||
    response.headers.get("cache-control") !== "no-store" ||
    !/^application\/json(?:\s*;|$)/i.test(response.headers.get("content-type") ?? "")
  ) {
    throw new WireFailure();
  }
  const reader = response.body?.getReader();
  if (!reader) throw new WireFailure();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let size = 0,
    raw = "";
  try {
    for (;;) {
      const { value, done } = await reader.read();
      if (value) size += value.byteLength;
      if (size > MAX_RESPONSE) throw new WireFailure();
      try {
        raw += decoder.decode(value, { stream: !done });
      } catch (error) {
        if (error instanceof TypeError) throw new WireFailure();
        throw error;
      }
      if (done) return raw;
    }
  } catch (primary) {
    try {
      await reader.cancel();
    } catch (cleanup) {
      if (primary !== cleanup)
        throw new AggregateError([primary, cleanup], "Response processing and cleanup failed");
    }
    throw primary;
  } finally {
    reader.releaseLock();
  }
}
