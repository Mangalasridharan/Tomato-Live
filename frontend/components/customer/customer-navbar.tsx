"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import {
  ChevronDown,
  ClipboardList,
  LogOut,
  MapPin,
  Search,
  ShoppingBag,
  Store,
  UserRound,
} from "lucide-react";
import { TomatoLogo } from "@/components/brand/tomato-logo";
import { useAuth } from "@/components/providers/auth-provider";
import { useCart } from "@/components/providers/cart-provider";
import { useDeliveryLocation } from "@/components/providers/location-provider";
import { ThemeToggle } from "@/components/ui/theme-toggle";
import { cn } from "@/lib/utils";

interface CustomerNavbarProps {
  searchQuery?: string;
  onSearchChange?: (value: string) => void;
  showSearch?: boolean;
}

export function CustomerNavbar({
  searchQuery = "",
  onSearchChange,
  showSearch = false,
}: CustomerNavbarProps) {
  const pathname = usePathname();
  const router = useRouter();
  const { user, logout } = useAuth();
  const { totalItems, setDrawerOpen } = useCart();
  const { location, locations, setLocationById } = useDeliveryLocation();

  const [locationOpen, setLocationOpen] = useState(false);
  const [profileOpen, setProfileOpen] = useState(false);

  const locationRef = useRef<HTMLDivElement>(null);
  const profileRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    function handleOutside(event: MouseEvent) {
      if (
        locationRef.current &&
        !locationRef.current.contains(event.target as Node)
      ) {
        setLocationOpen(false);
      }
      if (
        profileRef.current &&
        !profileRef.current.contains(event.target as Node)
      ) {
        setProfileOpen(false);
      }
    }
    document.addEventListener("mousedown", handleOutside);
    return () => document.removeEventListener("mousedown", handleOutside);
  }, []);

  function handleLogout() {
    setProfileOpen(false);
    logout();
    router.replace("/login");
  }

  return (
    <header className="sticky top-0 z-30 border-b border-border bg-surface/95 backdrop-blur-sm">
      <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-3 px-4 sm:px-6">
        {/* Left: Logo & Location selector */}
        <div className="flex items-center gap-3 sm:gap-5 min-w-0">
          <Link
            href="/customer"
            className="shrink-0 rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/40"
          >
            <TomatoLogo size="sm" />
          </Link>

          <div className="relative hidden md:block" ref={locationRef}>
            <button
              type="button"
              onClick={() => setLocationOpen((prev) => !prev)}
              className="flex items-center gap-1.5 rounded-lg border border-border bg-background px-3 py-1.5 text-xs font-medium text-foreground transition-colors hover:bg-secondary cursor-pointer"
              aria-expanded={locationOpen}
              aria-haspopup="listbox"
            >
              <MapPin className="h-3.5 w-3.5 text-primary shrink-0" />
              <span className="max-w-[130px] truncate">{location.label}</span>
              <ChevronDown className="h-3.5 w-3.5 text-muted-foreground" />
            </button>

            {locationOpen && (
              <div
                className="absolute left-0 mt-2 w-72 rounded-xl border border-border bg-surface p-1.5 shadow-card z-40"
                role="listbox"
                aria-label="Select delivery location"
              >
                <p className="px-2.5 py-1.5 text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">
                  Bengaluru delivery areas
                </p>
                {locations.map((item) => {
                  const isSelected = item.id === location.id;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      role="option"
                      aria-selected={isSelected}
                      onClick={() => {
                        setLocationById(item.id);
                        setLocationOpen(false);
                      }}
                      className={cn(
                        "flex w-full flex-col rounded-lg px-2.5 py-2 text-left transition-colors cursor-pointer",
                        isSelected
                          ? "bg-primary-soft text-primary"
                          : "hover:bg-secondary text-foreground"
                      )}
                    >
                      <span className="text-xs font-semibold">{item.label}</span>
                      <span className="text-[11px] text-muted-foreground truncate">
                        {item.address}
                      </span>
                    </button>
                  );
                })}
              </div>
            )}
          </div>
        </div>

        {/* Center: Search bar (desktop) */}
        {showSearch && onSearchChange && (
          <div className="hidden lg:flex flex-1 max-w-md mx-4">
            <div className="relative w-full">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
              <input
                type="search"
                value={searchQuery}
                onChange={(event) => onSearchChange(event.target.value)}
                placeholder="Search restaurants or dishes…"
                aria-label="Search restaurants or dishes"
                className="h-9 w-full rounded-lg border border-input bg-background pl-9 pr-3 text-sm text-foreground placeholder:text-muted-foreground focus-visible:border-primary focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/15"
              />
            </div>
          </div>
        )}

        {/* Right: My Orders, Cart, Theme, Profile */}
        <div className="flex items-center gap-1.5 sm:gap-2 shrink-0">
          <Link
            href="/customer/orders"
            className={cn(
              "inline-flex h-9 items-center gap-1.5 rounded-lg px-2.5 sm:px-3 text-xs font-medium transition-colors",
              pathname?.startsWith("/customer/orders")
                ? "bg-primary-soft text-primary"
                : "text-muted-foreground hover:bg-secondary hover:text-foreground"
            )}
          >
            <ClipboardList className="h-4 w-4" />
            <span className="hidden sm:inline">My Orders</span>
          </Link>

          <button
            type="button"
            onClick={() => setDrawerOpen(true)}
            className="relative inline-flex h-9 items-center gap-1.5 rounded-lg border border-border bg-surface px-2.5 sm:px-3 text-xs font-medium text-foreground transition-colors hover:bg-secondary cursor-pointer"
            aria-label={`Open shopping cart with ${totalItems} items`}
          >
            <ShoppingBag className="h-4 w-4 text-primary" />
            <span className="hidden sm:inline">Cart</span>
            <span
              className={cn(
                "inline-flex h-5 min-w-[1.25rem] items-center justify-center rounded-full px-1 text-[11px] font-semibold tabular-nums",
                totalItems > 0
                  ? "bg-primary text-primary-foreground"
                  : "bg-secondary text-muted-foreground"
              )}
            >
              {totalItems}
            </span>
          </button>

          <ThemeToggle className="h-9 w-9" />

          <div className="relative" ref={profileRef}>
            <button
              type="button"
              onClick={() => setProfileOpen((prev) => !prev)}
              className="flex h-9 items-center gap-2 rounded-lg border border-border bg-surface px-2 sm:px-2.5 text-xs font-medium text-foreground transition-colors hover:bg-secondary cursor-pointer"
              aria-expanded={profileOpen}
              aria-haspopup="menu"
            >
              <span className="flex h-6 w-6 items-center justify-center rounded-full bg-primary-soft text-[11px] font-semibold text-primary">
                {user?.name?.charAt(0).toUpperCase() ?? "U"}
              </span>
              <span className="hidden md:inline max-w-[100px] truncate">
                {user?.name ?? "Account"}
              </span>
              <ChevronDown className="h-3.5 w-3.5 text-muted-foreground hidden sm:inline" />
            </button>

            {profileOpen && (
              <div
                className="absolute right-0 mt-2 w-56 rounded-xl border border-border bg-surface p-1.5 shadow-card z-40"
                role="menu"
              >
                <div className="border-b border-border px-2.5 py-2 mb-1">
                  <p className="text-xs font-semibold text-foreground truncate">
                    {user?.name ?? "Guest"}
                  </p>
                  <p className="text-[11px] text-muted-foreground truncate">
                    {user?.email ?? ""}
                  </p>
                </div>

                <Link
                  href="/account"
                  onClick={() => setProfileOpen(false)}
                  role="menuitem"
                  className="flex items-center gap-2 rounded-lg px-2.5 py-2 text-xs font-medium text-foreground transition-colors hover:bg-secondary"
                >
                  <UserRound className="h-3.5 w-3.5 text-muted-foreground" />
                  Profile & Account
                </Link>

                <Link
                  href="/customer/orders"
                  onClick={() => setProfileOpen(false)}
                  role="menuitem"
                  className="flex items-center gap-2 rounded-lg px-2.5 py-2 text-xs font-medium text-foreground transition-colors hover:bg-secondary"
                >
                  <ClipboardList className="h-3.5 w-3.5 text-muted-foreground" />
                  My Orders
                </Link>

                {user?.role === "RESTAURANT" && (
                  <Link
                    href="/restaurant"
                    onClick={() => setProfileOpen(false)}
                    role="menuitem"
                    className="flex items-center gap-2 rounded-lg px-2.5 py-2 text-xs font-medium text-foreground transition-colors hover:bg-secondary"
                  >
                    <Store className="h-3.5 w-3.5 text-muted-foreground" />
                    Restaurant Dashboard
                  </Link>
                )}

                <button
                  type="button"
                  role="menuitem"
                  onClick={handleLogout}
                  className="mt-1 flex w-full items-center gap-2 rounded-lg border-t border-border px-2.5 pt-2.5 pb-2 text-xs font-medium text-destructive transition-colors hover:bg-primary-soft cursor-pointer"
                >
                  <LogOut className="h-3.5 w-3.5" />
                  Sign out
                </button>
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Mobile location & search bar */}
      <div className="border-t border-border px-4 py-2.5 md:hidden flex flex-col gap-2">
        <div className="flex items-center gap-2">
          <MapPin className="h-3.5 w-3.5 text-primary shrink-0" />
          <label htmlFor="mobile-location-select" className="sr-only">
            Delivery location
          </label>
          <select
            id="mobile-location-select"
            value={location.id}
            onChange={(event) => setLocationById(event.target.value)}
            className="w-full bg-transparent text-xs font-medium text-foreground focus:outline-none"
          >
            {locations.map((item) => (
              <option
                key={item.id}
                value={item.id}
                className="bg-surface text-foreground"
              >
                {item.label} — Bengaluru
              </option>
            ))}
          </select>
        </div>

        {showSearch && onSearchChange && (
          <div className="relative w-full">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground" />
            <input
              type="search"
              value={searchQuery}
              onChange={(event) => onSearchChange(event.target.value)}
              placeholder="Search restaurants or dishes…"
              aria-label="Search restaurants or dishes"
              className="h-9 w-full rounded-lg border border-input bg-background pl-8.5 pr-3 text-xs text-foreground placeholder:text-muted-foreground focus-visible:border-primary focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/15"
            />
          </div>
        )}
      </div>
    </header>
  );
}
