"use client";

import { useEffect, useState, type ReactNode } from "react";
import { AuthGuard } from "@/components/auth/auth-guard";
import { useAuth } from "@/components/providers/auth-provider";
import { RestaurantSidebar } from "@/components/restaurant/restaurant-sidebar";
import { getRestaurants } from "@/lib/api/restaurants";

function RestaurantShell({ children }: { children: ReactNode }) {
  const { user, isAuthenticated } = useAuth();
  const [restaurantName, setRestaurantName] = useState<string>(
    "Restaurant Console"
  );

  useEffect(() => {
    if (!isAuthenticated || !user?.id || user.role !== "RESTAURANT") {
      return;
    }

    let active = true;
    getRestaurants()
      .then((list) => {
        if (!active) return;
        const owned = list.find((item) => item.ownerId === user.id);
        setRestaurantName(owned?.name ?? "No linked profile");
      })
      .catch(() => {
        if (!active) return;
        setRestaurantName("Restaurant Console");
      });

    return () => {
      active = false;
    };
  }, [isAuthenticated, user?.id, user?.role]);

  return (
    <div className="min-h-screen flex flex-col lg:flex-row bg-background">
      <RestaurantSidebar restaurantName={restaurantName} />
      <main className="flex-1 min-w-0 px-4 py-6 sm:px-6 lg:px-8 lg:py-8">
        {children}
      </main>
    </div>
  );
}

export default function RestaurantLayout({
  children,
}: {
  children: ReactNode;
}) {
  return (
    <AuthGuard>
      <RestaurantShell>{children}</RestaurantShell>
    </AuthGuard>
  );
}
