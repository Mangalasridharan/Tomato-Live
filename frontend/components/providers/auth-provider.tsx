"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { loginUser, registerUser } from "@/lib/api/auth";
import { registerUnauthorizedHandler } from "@/lib/api/client";
import { getTokenExpiryMs, isTokenExpired } from "@/lib/auth/jwt";
import {
  clearSession,
  getStoredSession,
  saveSession,
  TOKEN_STORAGE_KEY,
  USER_STORAGE_KEY,
} from "@/lib/auth/session";
import type {
  AuthSession,
  LoginRequest,
  RegisterRequest,
  UserResponse,
} from "@/types/auth";

interface AuthContextValue {
  session: AuthSession | null;
  user: UserResponse | null;
  token: string | null;
  tokenExpiryMs: number | null;
  isAuthenticated: boolean;
  isInitializing: boolean;
  sessionExpired: boolean;
  login: (credentials: LoginRequest) => Promise<AuthSession>;
  register: (payload: RegisterRequest) => Promise<UserResponse>;
  logout: (options?: { expired?: boolean }) => void;
  clearSessionExpiredFlag: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [isInitializing, setIsInitializing] = useState(true);
  const [sessionExpired, setSessionExpired] = useState(false);
  const expiryTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const clearExpiryTimer = useCallback(() => {
    if (expiryTimerRef.current !== null) {
      clearTimeout(expiryTimerRef.current);
      expiryTimerRef.current = null;
    }
  }, []);

  const logout = useCallback(
    (options?: { expired?: boolean }) => {
      clearExpiryTimer();
      clearSession();
      setSession(null);
      setSessionExpired(Boolean(options?.expired));
    },
    [clearExpiryTimer]
  );

  const scheduleExpiryCheck = useCallback(
    (token: string) => {
      function schedule(currentToken: string) {
        clearExpiryTimer();
        const expiryMs = getTokenExpiryMs(currentToken);
        if (!expiryMs) {
          logout({ expired: true });
          return;
        }
        const remainingMs = expiryMs - Date.now();
        if (remainingMs <= 0) {
          logout({ expired: true });
          return;
        }
        // Cap setTimeout delay to 2^31 - 1 ms (~24.8 days) to avoid overflow
        const safeDelay = Math.min(remainingMs, 2_147_483_647);
        expiryTimerRef.current = setTimeout(() => {
          if (isTokenExpired(currentToken)) {
            logout({ expired: true });
          } else {
            schedule(currentToken);
          }
        }, safeDelay);
      }

      schedule(token);
    },
    [clearExpiryTimer, logout]
  );

  useEffect(() => {
    let active = true;
    queueMicrotask(() => {
      if (!active) return;
      const { session: stored, expired } = getStoredSession();
      if (stored) {
        setSession(stored);
        setSessionExpired(false);
        scheduleExpiryCheck(stored.token);
      } else if (expired) {
        setSessionExpired(true);
      }
      setIsInitializing(false);
    });

    registerUnauthorizedHandler(() => logout({ expired: true }));
    return () => {
      active = false;
      clearExpiryTimer();
      registerUnauthorizedHandler(null);
    };
  }, [clearExpiryTimer, logout, scheduleExpiryCheck]);

  useEffect(() => {
    function handleStorage(event: StorageEvent) {
      if (event.key !== TOKEN_STORAGE_KEY && event.key !== USER_STORAGE_KEY) {
        return;
      }
      const { session: synced, expired } = getStoredSession();
      if (synced) {
        setSession(synced);
        setSessionExpired(false);
        scheduleExpiryCheck(synced.token);
      } else {
        clearExpiryTimer();
        setSession(null);
        if (expired) setSessionExpired(true);
      }
    }

    window.addEventListener("storage", handleStorage);
    return () => window.removeEventListener("storage", handleStorage);
  }, [clearExpiryTimer, scheduleExpiryCheck]);

  const login = useCallback(
    async (credentials: LoginRequest): Promise<AuthSession> => {
      const response = await loginUser(credentials);
      const nextSession: AuthSession = {
        token: response.data.token,
        user: response.data.user,
      };
      saveSession(nextSession);
      setSession(nextSession);
      setSessionExpired(false);
      scheduleExpiryCheck(nextSession.token);
      return nextSession;
    },
    [scheduleExpiryCheck]
  );

  const register = useCallback(
    async (payload: RegisterRequest): Promise<UserResponse> => {
      const response = await registerUser(payload);
      return response.data;
    },
    []
  );

  const clearSessionExpiredFlag = useCallback(() => {
    setSessionExpired(false);
  }, []);

  const tokenExpiryMs = useMemo(
    () => (session?.token ? getTokenExpiryMs(session.token) : null),
    [session]
  );

  const value = useMemo<AuthContextValue>(
    () => ({
      session,
      user: session?.user ?? null,
      token: session?.token ?? null,
      tokenExpiryMs,
      isAuthenticated: Boolean(session?.token && session?.user),
      isInitializing,
      sessionExpired,
      login,
      register,
      logout,
      clearSessionExpiredFlag,
    }),
    [
      session,
      tokenExpiryMs,
      isInitializing,
      sessionExpired,
      login,
      register,
      logout,
      clearSessionExpiredFlag,
    ]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error("useAuth must be used within an AuthProvider");
  }
  return context;
}
