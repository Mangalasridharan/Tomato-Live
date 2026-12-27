"use client";

import { useCallback, useEffect, useState } from "react";
import { AlertCircle, Lock, Store, UtensilsCrossed } from "lucide-react";
import { useAuth } from "@/components/providers/auth-provider";
import { EmptyState } from "@/components/shared/empty-state";
import { ErrorState } from "@/components/shared/error-state";
import { FoodImage } from "@/components/shared/food-image";
import { LoadingSkeleton } from "@/components/shared/loading-skeleton";
import { VegIndicator } from "@/components/shared/veg-indicator";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { ApiError } from "@/lib/api/client";
import { getRestaurantMenu, getRestaurants } from "@/lib/api/restaurants";
import { formatINR } from "@/lib/format";
import type { MenuItem, Restaurant } from "@/types/ordering";

export default function RestaurantMenuManagementPage() {
  const { user } = useAuth();
  const isRestaurantRole = user?.role === "RESTAURANT";

  const [restaurant, setRestaurant] = useState<Restaurant | null>(null);
  const [items, setItems] = useState<MenuItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadMenu = useCallback(async () => {
    if (!user?.id || !isRestaurantRole) {
      setRestaurant(null);
      setItems([]);
      setLoading(false);
      return;
    }

    setLoading(true);
    setError(null);
    try {
      const restaurants = await getRestaurants();
      const owned = restaurants.find((item) => item.ownerId === user.id) ?? null;
      setRestaurant(owned);
      if (!owned) {
        setItems([]);
        return;
      }
      const data = await getRestaurantMenu(owned.id);
      setItems(data);
    } catch (err) {
      setError(
        err instanceof ApiError ? err.message : "Unable to load menu items."
      );
    } finally {
      setLoading(false);
    }
  }, [user, isRestaurantRole]);

  useEffect(() => {
    const id = setTimeout(() => {
      void loadMenu();
    }, 0);
    return () => clearTimeout(id);
  }, [loadMenu]);

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-foreground">
            Menu
          </h1>
          <p className="text-sm text-muted-foreground">
            {restaurant
              ? `${restaurant.name} — read-only view of your current menu.`
              : "Read-only view of your restaurant menu."}
          </p>
        </div>

        <span className="inline-flex items-center gap-1.5 rounded-full border border-border bg-surface px-3 py-1 text-xs font-medium text-muted-foreground">
          <Lock className="h-3 w-3" />
          Read-only preview
        </span>
      </div>

      {!isRestaurantRole ? (
        <Alert variant="destructive">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
          <AlertDescription>
            Signed in as{" "}
            <span className="font-semibold text-foreground">{user?.role}</span>.
            Menu management requires a{" "}
            <span className="font-semibold text-foreground">RESTAURANT</span>{" "}
            account.
          </AlertDescription>
        </Alert>
      ) : loading ? (
        <div className="space-y-3">
          {Array.from({ length: 4 }).map((_, index) => (
            <LoadingSkeleton key={index} className="h-16 w-full rounded-xl" />
          ))}
        </div>
      ) : error ? (
        <ErrorState
          title="Could not load menu"
          message={error}
          onRetry={loadMenu}
        />
      ) : !restaurant ? (
        <EmptyState
          icon={Store}
          title="No restaurant profile linked"
          description="Public registration does not provision a restaurant profile. Use Swagger POST /api/eval/actors to create a test restaurant account for local demos."
        />
      ) : items.length === 0 ? (
        <EmptyState
          icon={UtensilsCrossed}
          title="No menu items found"
          description="Menu items configured in the backend will appear here."
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-border bg-surface">
          <div className="overflow-x-auto">
            <table className="w-full min-w-[640px] text-left text-sm">
              <thead className="border-b border-border bg-secondary/50 text-xs font-semibold uppercase tracking-wider text-muted-foreground">
                <tr>
                  <th className="px-4 py-3">Dish</th>
                  <th className="px-4 py-3">Category</th>
                  <th className="px-4 py-3">Type</th>
                  <th className="px-4 py-3">Price</th>
                  <th className="px-4 py-3">Availability</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {items.map((item) => (
                  <tr
                    key={item.id}
                    className="transition-colors hover:bg-secondary/35"
                  >
                    <td className="px-4 py-3">
                      <div className="flex items-center gap-3">
                        <div className="h-11 w-14 shrink-0 overflow-hidden rounded-lg border border-border bg-secondary">
                          <FoodImage
                            src={item.imageUrl}
                            alt={item.name}
                            fallbackLabel={item.name}
                          />
                        </div>
                        <span className="font-medium text-foreground">
                          {item.name}
                        </span>
                      </div>
                    </td>
                    <td className="px-4 py-3 text-muted-foreground">
                      {item.category}
                    </td>
                    <td className="px-4 py-3">
                      <VegIndicator vegetarian={item.vegetarian} showLabel />
                    </td>
                    <td className="px-4 py-3 font-semibold text-foreground tabular-nums">
                      {formatINR(item.price)}
                    </td>
                    <td className="px-4 py-3">
                      <Badge
                        variant={item.available ? "success" : "secondary"}
                      >
                        {item.available ? "Available" : "Unavailable"}
                      </Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </div>
  );
}
