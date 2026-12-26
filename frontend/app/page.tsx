"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";
import { Loader2 } from "lucide-react";
import { useAuth } from "@/components/providers/auth-provider";

export default function HomePage() {
  const router = useRouter();
  const { isAuthenticated, isInitializing, sessionExpired } = useAuth();

  useEffect(() => {
    if (isInitializing) return;
    if (isAuthenticated) {
      router.replace("/account");
    } else {
      router.replace(sessionExpired ? "/login?reason=expired" : "/login");
    }
  }, [isAuthenticated, isInitializing, router, sessionExpired]);

  return (
    <div className="flex min-h-screen items-center justify-center bg-background">
      <div className="flex items-center gap-2.5 text-sm text-muted-foreground">
        <Loader2 className="h-4 w-4 animate-spin text-primary" />
        <span>Loading Tomato Live…</span>
      </div>
    </div>
  );
}
