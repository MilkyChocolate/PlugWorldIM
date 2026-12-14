import en from "./en.js";
import zhCN from "./zh-CN.js";
import jaJP from "./ja-JP.js";
export type Locale = "en" | "zh-CN" | "ja-JP";
export const locales: readonly Locale[] = ["en", "zh-CN", "ja-JP"];
export const languageNames = ["English", "简体中文", "日本語"] as const;
export const languageEntry = "Language / 语言 / 言語";
export function validLocale(value: unknown): value is Locale {
  return value === "en" || value === "zh-CN" || value === "ja-JP";
}
export const resources: Record<Locale, Record<string, string>> = { en, "zh-CN": zhCN, "ja-JP": jaJP };
// Display-only lookup. Wire values, user text and stable application IDs never pass through this function.
export function translate(
  locale: unknown,
  key: string,
  params: Record<string, string | number> = {},
  data = resources,
): string {
  const language = validLocale(locale) ? locale : "en";
  if (!Object.hasOwn(data.en, key)) throw new Error("Missing English language key: " + key);
  const table = data[language];
  const template = table && Object.hasOwn(table, key) ? table[key] : data.en[key];
  if (template === undefined) throw new Error("Missing English language key: " + key);
  return template.replace(/\{([A-Za-z]+)\}/g, (_, name: string) => String(params[name] ?? "{" + name + "}"));
}
export const errorKeys: Record<string, string> = {
  USER_NOT_FOUND: "error.userNotFound",
  FRIEND_SELF_NOT_ALLOWED: "error.friendSelf",
  FRIENDSHIP_STATE_CONFLICT: "error.friendState",
  session_expired: "auth.expired",
  invalid_credentials: "error.credentials",
  connection_unavailable: "error.connection",
  invalid_server_response: "error.response",
  request_failed: "error.request",
  secure_credential_storage_unavailable: "error.secure",
  secure_credential_metadata_invalid: "error.secureMetadata",
  use_an_https_server_origin: "error.https",
  VALIDATION_FAILED: "error.validation",
  AUTHORIZATION_DENIED: "error.denied",
  MESSAGE_REQUEST_CONFLICT: "error.conflict",
  MESSAGE_COMMIT_FAILED: "error.commit",
  USERNAME_ALREADY_EXISTS: "error.usernameExists",
  PROTOCOL_VERSION_UNSUPPORTED: "error.protocol",
  AUTH_REQUIRED: "error.authentication",
  AUTH_TOKEN_INVALID: "auth.expired",
  AUTH_TOKEN_EXPIRED: "auth.expired",
  AUTH_SESSION_REVOKED: "auth.expired",
  AUTH_SESSION_EPOCH_STALE: "auth.expired",
  AUTH_CLIENT_TYPE_MISMATCH: "auth.expired",
  storage: "error.history",
  protocol: "connection.protocol_error",
  authentication: "error.authentication",
  transport: "error.connection",
  response: "error.response",
};
export function errorKey(kind: string): string {
  return Object.hasOwn(errorKeys, kind) ? errorKeys[kind] : "error.request";
}
export const sourceDisplayKeys: Record<string, string> = {
  Chat: "nav.chat",
  Friends: "nav.friends",
  Settings: "nav.settings",
  "Protocol error": "connection.protocol_error",
  "Session expired. Sign in again.": "auth.expired",
  "Invalid username or password": "auth.invalidCredentials",
  "Appearance could not be loaded": "error.appearanceLoad",
  "Appearance could not be saved": "error.appearanceSave",
  "System notification unavailable": "error.notification",
  "Local history unavailable": "error.history",
  "Conversation history unavailable": "error.conversationHistory",
  "Operation unavailable": "error.operation",
  "Passwords do not match": "error.passwordMismatch",
  "Use a 3–64 character username and a 12–256 character password": "error.registration",
  "No saved session for this server": "error.noSession",
  "Showing saved history while the secure session resumes": "error.resuming",
  "Session expired; secure credential cleanup failed": "error.cleanup",
  "Sync unavailable; showing local history": "error.syncLocal",
  "Message could not be saved": "error.saveMessage",
  "Retry unavailable": "error.retry",
  "Connection unavailable": "error.connection",
  "Use an HTTPS server origin": "error.https",
  "Invalid server response": "error.response",
  "Secure credential storage unavailable": "error.secure",
  "Secure credential metadata invalid": "error.secureMetadata",
  "Request failed": "error.request",
  "Session expired": "auth.expired",
  "会话已失效，请重新登录。": "auth.expired",
};
export function displayText(locale: unknown, value: string): string {
  if (value === "") return "";
  if (value.startsWith("Sync "))
    return translate(locale, "error.sync", { reason: translate(locale, errorKey(value.slice(5))) });
  const key = Object.hasOwn(sourceDisplayKeys, value)
    ? sourceDisplayKeys[value]
    : Object.hasOwn(errorKeys, value)
      ? errorKeys[value]
      : Object.hasOwn(resources.en, value)
        ? value
        : "error.operation";
  return translate(locale, key);
}
