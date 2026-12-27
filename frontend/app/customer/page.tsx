"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import { Leaf, Store } from "lucide-react";
import { CustomerNavbar } from "@/components/customer/customer-navbar";
import { RestaurantCard } from "@/components/customer/restaurant-card";
import { CategoryFilter } from "@/components/shared/category-filter";
import { EmptyState } from "@/components/shared/empty-state";
import { ErrorState } from "@/components/shared/error-state";
import { RestaurantCardSkeleton } from "@/components/shared/loading-skeleton";
import { getRestaurants, getRestaurantMenu } from "@/lib/api/restaurants";
import { ApiError } from "@/lib/api/client";
import { cn } from "@/lib/utils";
import type { MenuItem, Restaurant } from "@/types/ordering";

export default function CustomerHomePage() {
  const [restaurants, setRestaurants] = useState<Restaurant[]>([]);
  const [menusByRestaurant, setMenusByRestaurant] = useState<
    Record<string, MenuItem[]>
  >({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [searchQuery, setSearchQuery] = useState("");
  const [selectedCategory, setSelectedCategory] = useState("All");
  const [vegOnly, setVegOnly] = useState(false);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await getRestaurants();
      setRestaurants(list);

      const menuEntries = await Promise.all(
        list.map(async (restaurant) => {
          try {
            const items = await getRestaurantMenu(restaurant.id);
            return [restaurant.id, items] as const;
          } catch {
            return [restaurant.id, [] as MenuItem[]] as const;
          }
        })
      );
      setMenusByRestaurant(Object.fromEntries(menuEntries));
    } catch (err) {
      setError(
        err instanceof ApiError
          ? err.message
          : "Unable to load restaurants right now."
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    const id = setTimeout(() => {
      void loadData();
    }, 0);
    return () => clearTimeout(id);
  }, [loadData]);

  const categories = useMemo(() => {
    const allCategories = Object.values(menusByRestaurant)
      .flat()
      .map((item) => item.category)
      .filter(Boolean);
    return ["All", ...Array.from(new Set(allCategories))];
  }, [menusByRestaurant]);

  const filteredRestaurants = useMemo(() => {
    const query = searchQuery.trim().toLowerCase();
    return restaurants.filter((restaurant) => {
      const menu = menusByRestaurant[restaurant.id] ?? [];

      if (
        selectedCategory !== "All" &&
        !menu.some((item) => item.category === selectedCategory)
      ) {
        return false;
      }

      if (vegOnly && !menu.some((item) => item.vegetarian)) {
        return false;
      }

      if (!query) return true;

      const matchesRestaurant =
        restaurant.name.toLowerCase().includes(query) ||
        restaurant.address.toLowerCase().includes(query);

      const matchesDish = menu.some(
        (item) =>
          item.name.toLowerCase().includes(query) ||
          item.category.toLowerCase().includes(query)
      );

      return matchesRestaurant || matchesDish;
    });
  }, [restaurants, menusByRestaurant, selectedCategory, vegOnly, searchQuery]);

  return (
    <>
      <CustomerNavbar
        showSearch
        searchQuery={searchQuery}
        onSearchChange={setSearchQuery}
      />

      <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-8 sm:px-6 space-y-6">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-foreground">
            Restaurants
          </h1>
          <p className="text-sm text-muted-foreground">
            Browse active restaurants and menus from the backend.
          </p>
        </div>

        {/* Filters */}
        {(categories.length > 1 || restaurants.length > 0) && (
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
            {categories.length > 1 ? (
              <CategoryFilter
                categories={categories}
                selected={selectedCategory}
                onSelect={setSelectedCategory}
              />
            ) : (
              <div />
            )}

            <button
              type="button"
              onClick={() => setVegOnly((prev) => !prev)}
              aria-pressed={vegOnly}
              className={cn(
                "inline-flex shrink-0 items-center justify-center gap-1.5 rounded-full border px-3.5 py-1.5 text-xs font-medium transition-colors cursor-pointer w-fit",
                vegOnly
                  ? "border-emerald-600 bg-emerald-50 text-emerald-700 dark:border-emerald-500/50 dark:bg-emerald-500/15 dark:text-emerald-300"
                  : "border-border bg-surface text-muted-foreground hover:text-foreground"
              )}
            >
              <Leaf className="h-3.5 w-3.5" />
              Has Veg Items
            </button>
          </div>
        )}

        {/* Content */}
        {loading ? (
          <div className="grid gap-5 sm:grid-cols-2 lg:grid-cols-3">
            {Array.from({ length: 3 }).map((_, index) => (
              <RestaurantCardSkeleton key={index} />
            ))}
          </div>
        ) : error ? (
          <ErrorState
            title="Could not load restaurants"
            message={error}
            onRetry={loadData}
          />
        ) : filteredRestaurants.length === 0 ? (
          <EmptyState
            icon={Store}
            title={
              restaurants.length === 0
                ? "No active restaurants available"
                : "No restaurants match your filters"
            }
            description={
              restaurants.length === 0
                ? "Create or activate a restaurant in the backend to browse menus here."
                : "Try clearing your search or selecting another menu category."
            }
          />
        ) : (
          <section
            aria-label="Restaurants"
            className="grid gap-5 sm:grid-cols-2 lg:grid-cols-3"
          >
            {filteredRestaurants.map((restaurant) => (
              <RestaurantCard key={restaurant.id} restaurant={restaurant} />
            ))}
          </section>
        )}
      </main>
    </>
  );
}
