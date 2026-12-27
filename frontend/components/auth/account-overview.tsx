"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import {
  ArrowRight,
  BadgeCheck,
  CalendarClock,
  LogOut,
  Mail,
  ShieldCheck,
  Store,
  UserRound,
  UtensilsCrossed,
} from "lucide-react";
import { TomatoLogo } from "@/components/brand/tomato-logo";
import { useAuth } from "@/components/providers/auth-provider";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ThemeToggle } from "@/components/ui/theme-toggle";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import type { UserRole } from "@/types/auth";

const ROLE_LABELS: Record<UserRole, string> = {
  CUSTOMER: "Customer",
  RESTAURANT: "Restaurant",
  RIDER: "Rider",
  ADMIN: "Admin",
};

function formatDateTime(value: string | number | null): string {
  if (!value) return "—";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "—";
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: "medium",
    timeStyle: "short",
  }).format(date);
}

export function AccountOverview() {
  const router = useRouter();
  const { user, tokenExpiryMs, logout } = useAuth();

  if (!user) return null;

  function handleLogout() {
    logout();
    router.replace("/login");
  }

  return (
    <div className="min-h-screen bg-background flex flex-col">
      <header className="border-b border-border bg-surface">
        <div className="mx-auto flex h-16 max-w-4xl items-center justify-between px-6">
          <TomatoLogo size="sm" />
          <div className="flex items-center gap-2">
            <ThemeToggle />
            <Button variant="outline" size="sm" onClick={handleLogout}>
              <LogOut className="h-4 w-4" />
              Sign out
            </Button>
          </div>
        </div>
      </header>

      <main className="mx-auto flex w-full max-w-4xl flex-1 flex-col justify-center px-6 py-12">
        <div className="space-y-6">
          <div className="space-y-1.5">
            <Badge variant="success">
              <ShieldCheck className="h-3.5 w-3.5" />
              Authenticated session
            </Badge>
            <h1 className="text-2xl font-semibold tracking-tight text-foreground">
              Hello, {user.name}
            </h1>
            <p className="text-sm text-muted-foreground">
              Your Tomato Live account is active. Role-specific workspaces will
              be available here in a future update.
            </p>
          </div>

          <Card>
            <CardHeader className="border-b border-border/80 pb-5">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="space-y-1">
                  <CardTitle>Workspaces</CardTitle>
                  <CardDescription>
                    Jump directly to customer ordering or restaurant operations.
                  </CardDescription>
                </div>
              </div>
            </CardHeader>
            <CardContent className="grid gap-3 pt-5 sm:grid-cols-2">
              <Link
                href="/customer"
                className="group flex items-center justify-between rounded-xl border border-border bg-background p-4 transition-colors hover:border-primary/50"
              >
                <div className="flex items-center gap-3">
                  <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-primary-soft text-primary">
                    <UtensilsCrossed className="h-4 w-4" />
                  </div>
                  <div>
                    <p className="text-sm font-semibold text-foreground">
                      Customer Ordering
                    </p>
                    <p className="text-xs text-muted-foreground">
                      Browse menus & place orders
                    </p>
                  </div>
                </div>
                <ArrowRight className="h-4 w-4 text-muted-foreground transition-transform group-hover:translate-x-0.5 group-hover:text-primary" />
              </Link>

              <Link
                href="/restaurant"
                className="group flex items-center justify-between rounded-xl border border-border bg-background p-4 transition-colors hover:border-primary/50"
              >
                <div className="flex items-center gap-3">
                  <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-secondary text-foreground">
                    <Store className="h-4 w-4" />
                  </div>
                  <div>
                    <p className="text-sm font-semibold text-foreground">
                      Restaurant Dashboard
                    </p>
                    <p className="text-xs text-muted-foreground">
                      Manage orders & view menu
                    </p>
                  </div>
                </div>
                <ArrowRight className="h-4 w-4 text-muted-foreground transition-transform group-hover:translate-x-0.5 group-hover:text-primary" />
              </Link>
            </CardContent>
          </Card>

          <Card>
            <CardHeader className="border-b border-border/80 pb-5">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="space-y-1">
                  <CardTitle>Account details</CardTitle>
                  <CardDescription>
                    Information returned from your authenticated session.
                  </CardDescription>
                </div>
                <Badge variant="default">{ROLE_LABELS[user.role]}</Badge>
              </div>
            </CardHeader>
            <CardContent className="pt-6">
              <dl className="grid gap-5 sm:grid-cols-2">
                <div className="space-y-1">
                  <dt className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wider text-muted-foreground">
                    <UserRound className="h-3.5 w-3.5" />
                    Full name
                  </dt>
                  <dd className="text-sm font-medium text-foreground">
                    {user.name}
                  </dd>
                </div>

                <div className="space-y-1">
                  <dt className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wider text-muted-foreground">
                    <Mail className="h-3.5 w-3.5" />
                    Email address
                  </dt>
                  <dd className="text-sm font-medium text-foreground break-all">
                    {user.email}
                  </dd>
                </div>

                <div className="space-y-1">
                  <dt className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wider text-muted-foreground">
                    <BadgeCheck className="h-3.5 w-3.5" />
                    Role & status
                  </dt>
                  <dd className="flex items-center gap-2 text-sm font-medium text-foreground">
                    <span>{ROLE_LABELS[user.role]}</span>
                    <span className="text-border">•</span>
                    <span
                      className={
                        user.enabled ? "text-success" : "text-destructive"
                      }
                    >
                      {user.enabled ? "Active" : "Disabled"}
                    </span>
                  </dd>
                </div>

                <div className="space-y-1">
                  <dt className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wider text-muted-foreground">
                    <CalendarClock className="h-3.5 w-3.5" />
                    Session expires
                  </dt>
                  <dd className="text-sm font-medium text-foreground">
                    {formatDateTime(tokenExpiryMs)}
                  </dd>
                </div>

                <div className="space-y-1 sm:col-span-2 pt-2 border-t border-border/70">
                  <dt className="text-xs font-medium uppercase tracking-wider text-muted-foreground">
                    User ID
                  </dt>
                  <dd className="font-mono text-xs text-muted-foreground break-all">
                    {user.id}
                  </dd>
                </div>
              </dl>
            </CardContent>
          </Card>
        </div>
      </main>
    </div>
  );
}
