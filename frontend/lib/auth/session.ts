import type { AuthSession, UserResponse } from "@/types/auth";
import { getTokenExpiryMs, isTokenExpired } from "@/lib/auth/jwt";

const TOKEN_STORAGE_KEY = "tomato_live_token";
const USER_STORAGE_KEY = "tomato_live_user";
const SESSION_COOKIE_NAME = "tomato_live_session";

function isBrowser(): boolean {
  return typeof window !== "undefined";
}

function setSessionCookie(token: string): void {
  if (!isBrowser()) return;
  const expiryMs = getTokenExpiryMs(token);
  const maxAge = expiryMs
    ? Math.max(0, Math.floor((expiryMs - Date.now()) / 1000))
    : 86400;
  const secure = window.location.protocol === "https:" ? "; Secure" : "";
  document.cookie = `${SESSION_COOKIE_NAME}=1; Path=/; Max-Age=${maxAge}; SameSite=Lax${secure}`;
}

function clearSessionCookie(): void {
  if (!isBrowser()) return;
  document.cookie = `${SESSION_COOKIE_NAME}=; Path=/; Max-Age=0; SameSite=Lax`;
}

export function saveSession(session: AuthSession): void {
  if (!isBrowser()) return;
  try {
    window.localStorage.setItem(TOKEN_STORAGE_KEY, session.token);
    window.localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(session.user));
    setSessionCookie(session.token);
  } catch {
    // Storage quota or privacy mode fallback is intentionally silent
  }
}

export function clearSession(): void {
  if (!isBrowser()) return;
  try {
    window.localStorage.removeItem(TOKEN_STORAGE_KEY);
    window.localStorage.removeItem(USER_STORAGE_KEY);
    clearSessionCookie();
  } catch {
    // Ignore storage access errors
  }
}

export function getStoredToken(): string | null {
  if (!isBrowser()) return null;
  try {
    return window.localStorage.getItem(TOKEN_STORAGE_KEY);
  } catch {
    return null;
  }
}

export function getStoredSession(): {
  session: AuthSession | null;
  expired: boolean;
} {
  if (!isBrowser()) {
    return { session: null, expired: false };
  }

  try {
    const token = window.localStorage.getItem(TOKEN_STORAGE_KEY);
    const rawUser = window.localStorage.getItem(USER_STORAGE_KEY);

    if (!token || !rawUser) {
      return { session: null, expired: false };
    }

    if (isTokenExpired(token)) {
      clearSession();
      return { session: null, expired: true };
    }

    const user = JSON.parse(rawUser) as UserResponse;
    if (!user?.id || !user?.email || !user?.role) {
      clearSession();
      return { session: null, expired: false };
    }

    return { session: { token, user }, expired: false };
  } catch {
    clearSession();
    return { session: null, expired: false };
  }
}

export { TOKEN_STORAGE_KEY, USER_STORAGE_KEY };
