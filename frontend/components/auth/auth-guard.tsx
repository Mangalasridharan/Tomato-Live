"use client";

import { useEffect, type ReactNode } from "react";
import { useRouter } from "next/navigation";
import { Loader2 } from "lucide-react";
import { useAuth } from "@/components/providers/auth-provider";

interface AuthGuardProps {
  children: ReactNode;
}

export function AuthGuard({ children }: AuthGuardProps) {
  const router = useRouter();
  const { isAuthenticated, isInitializing, sessionExpired } = useAuth();

  useEffect(() => {
    if (isInitializing) return;
    if (!isAuthenticated) {
      router.replace(sessionExpired ? "/login?reason=expired" : "/login");
    }
  }, [isAuthenticated, isInitializing, router, sessionExpired]);

  const showOverlay = isInitializing || !isAuthenticated;

  return (
    <>
      {children}
      {showOverlay && (
        <div
          className="fixed inset-0 z-50 flex flex-col items-center justify-center bg-background px-6"
          aria-live="polite"
        >
          <div className="flex items-center gap-2.5 text-sm text-muted-foreground">
            <Loader2 className="h-4 w-4 animate-spin text-primary" />
            <span>Verifying your session…</span>
          </div>
        </div>
      )}
    </>
  );
}
