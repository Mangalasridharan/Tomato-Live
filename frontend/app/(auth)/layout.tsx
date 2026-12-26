import Link from "next/link";
import type { ReactNode } from "react";
import { AuthArtwork } from "@/components/auth/auth-artwork";
import { TomatoLogo } from "@/components/brand/tomato-logo";
import { ThemeToggle } from "@/components/ui/theme-toggle";

export default function AuthLayout({ children }: { children: ReactNode }) {
  return (
    <div className="flex min-h-screen w-full bg-background">
      {/* Left Section (55% on desktop, hidden on mobile): Brand & illustration */}
      <AuthArtwork />

      {/* Right Section (45% on desktop, full width on mobile): Auth form */}
      <div className="flex w-full lg:w-[45%] flex-col justify-between bg-surface px-6 py-8 sm:px-10 md:px-14 lg:px-12 xl:px-16 lg:border-l lg:border-border">
        <header className="flex items-center justify-between gap-4">
          <Link
            href="/login"
            className="inline-flex rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/40"
          >
            <TomatoLogo size="md" />
          </Link>
          <ThemeToggle />
        </header>

        <main className="flex flex-1 items-center justify-center py-10">
          {children}
        </main>

        <footer className="flex flex-wrap items-center justify-between gap-2 text-xs text-muted-foreground">
          <span>© 2026 Tomato Live</span>
          <span>From kitchen to doorstep.</span>
        </footer>
      </div>
    </div>
  );
}
