"use client";

import { Suspense, useCallback, useEffect, useMemo, useState } from "react";
import Link from "next/link";
import { useParams } from "next/navigation";
import {
  ArrowLeft,
  ArrowRight,
  Leaf,
  MapPin,
  Search,
  ShoppingBag,
  UtensilsCrossed,
} from "lucide-react";
import { CartSummary } from "@/components/customer/cart-summary";
import { CustomerNavbar } from "@/components/customer/customer-navbar";
import { MenuItemCard } from "@/components/customer/menu-item-card";
import { useCart } from "@/components/providers/cart-provider";
import { CategoryFilter } from "@/components/shared/category-filter";
import { EmptyState } from "@/components/shared/empty-state";
import { ErrorState } from "@/components/shared/error-state";
import { LoadingSkeleton } from "@/components/shared/loading-skeleton";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ApiError } from "@/lib/api/client";
import { getRestaurantById, getRestaurantMenu } from "@/lib/api/restaurants";
import { formatINR } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { MenuItem, Restaurant } from "@/types/ordering";

function RestaurantMenuContent() {
  const params = useParams<{ id: string }>();
  const restaurantId = params?.id ?? "";
  const {
    totalItems,
    subtotal,
    addItem,
    updateQuantity,
    getItemQuantity,
    setDrawerOpen,
  } = useCart();

  const [restaurant, setRestaurant] = useState<Restaurant | null>(null);
  const [menuItems, setMenuItems] = useState<MenuItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [selectedCategory, setSelectedCategory] = useState("All");
  const [searchQuery, setSearchQuery] = useState("");
  const [vegOnly, setVegOnly] = useState(false);

  const loadRestaurant = useCallback(async () => {
    if (!restaurantId) return;
    setLoading(true);
    setError(null);
    try {
      const [restData, menuData] = await Promise.all([
        getRestaurantById(restaurantId),
        getRestaurantMenu(restaurantId),
      ]);
      setRestaurant(restData);
      setMenuItems(menuData);
    } catch (err) {
      setError(
        err instanceof ApiError
          ? err.message
          : "Unable to load this restaurant menu."
      );
    } finally {
      setLoading(false);
    }
  }, [restaurantId]);

  useEffect(() => {
    const id = setTimeout(() => {
      void loadRestaurant();
    }, 0);
    return () => clearTimeout(id);
  }, [loadRestaurant]);

  const categories = useMemo(() => {
    const unique = Array.from(new Set(menuItems.map((item) => item.category)));
    return ["All", ...unique];
  }, [menuItems]);

  const filteredItems = useMemo(() => {
    const query = searchQuery.trim().toLowerCase();
    return menuItems.filter((item) => {
      if (selectedCategory !== "All" && item.category !== selectedCategory) {
        return false;
      }
      if (vegOnly && !item.vegetarian) return false;
      if (!query) return true;
      return (
        item.name.toLowerCase().includes(query) ||
        item.description.toLowerCase().includes(query) ||
        item.category.toLowerCase().includes(query)
      );
    });
  }, [menuItems, selectedCategory, vegOnly, searchQuery]);

  return (
    <>
      <CustomerNavbar />

      <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 pb-28 sm:px-6 lg:pb-12 space-y-6">
        <Link
          href="/customer"
          className="inline-flex items-center gap-1.5 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground"
        >
          <ArrowLeft className="h-3.5 w-3.5" />
          Back to restaurants
        </Link>

        {loading ? (
          <div className="space-y-5">
            <LoadingSkeleton className="h-32 w-full rounded-xl" />
            <div className="grid gap-6 lg:grid-cols-[1fr_340px]">
              <div className="space-y-3">
                <LoadingSkeleton className="h-28 w-full rounded-xl" />
                <LoadingSkeleton className="h-28 w-full rounded-xl" />
              </div>
              <LoadingSkeleton className="hidden lg:block h-72 w-full rounded-xl" />
            </div>
          </div>
        ) : error || !restaurant ? (
          <ErrorState
            title="Unable to open menu"
            message={error ?? "Restaurant not found."}
            onRetry={loadRestaurant}
          />
        ) : (
          <>
            {/* Restaurant header */}
            <section className="rounded-xl border border-border bg-surface p-5 sm:p-6">
              <div className="flex flex-wrap items-start justify-between gap-4">
                <div className="space-y-1.5">
                  <div className="flex flex-wrap items-center gap-2">
                    <h1 className="text-xl sm:text-2xl font-semibold tracking-tight text-foreground">
                      {restaurant.name}
                    </h1>
                    <Badge variant={restaurant.active ? "success" : "secondary"}>
                      {restaurant.active ? "Open" : "Unavailable"}
                    </Badge>
                  </div>
                  <p className="flex items-center gap-1.5 text-xs sm:text-sm text-muted-foreground">
                    <MapPin className="h-3.5 w-3.5 shrink-0 text-primary" />
                    {restaurant.address}
                  </p>
                  <p className="font-mono text-[11px] text-muted-foreground">
                    Coordinates: {restaurant.latitude.toFixed(4)},{" "}
                    {restaurant.longitude.toFixed(4)}
                  </p>
                </div>
              </div>
            </section>

            {/* Menu & sticky cart */}
            <div className="grid gap-6 lg:grid-cols-[1fr_340px] items-start">
              <div className="space-y-5 min-w-0">
                {/* Menu controls */}
                <div className="space-y-3 rounded-xl border border-border bg-surface p-4">
                  <div className="flex flex-col gap-3 sm:flex-row sm:items-center">
                    <div className="relative flex-1">
                      <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
                      <input
                        type="search"
                        value={searchQuery}
                        onChange={(event) => setSearchQuery(event.target.value)}
                        placeholder="Search dishes in this menu…"
                        aria-label="Search within menu"
                        className="h-9 w-full rounded-lg border border-input bg-background pl-9 pr-3 text-sm text-foreground placeholder:text-muted-foreground focus-visible:border-primary focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/15"
                      />
                    </div>
                    <button
                      type="button"
                      onClick={() => setVegOnly((prev) => !prev)}
                      aria-pressed={vegOnly}
                      className={cn(
                        "inline-flex shrink-0 items-center justify-center gap-1.5 rounded-lg border px-3 h-9 text-xs font-medium transition-colors cursor-pointer w-fit",
                        vegOnly
                          ? "border-emerald-600 bg-emerald-50 text-emerald-700 dark:border-emerald-500/50 dark:bg-emerald-500/15 dark:text-emerald-300"
                          : "border-border bg-background text-muted-foreground hover:text-foreground"
                      )}
                    >
                      <Leaf className="h-3.5 w-3.5" />
                      Veg only
                    </button>
                  </div>

                  {categories.length > 1 && (
                    <CategoryFilter
                      categories={categories}
                      selected={selectedCategory}
                      onSelect={setSelectedCategory}
                    />
                  )}
                </div>

                {/* Dish list */}
                {filteredItems.length === 0 ? (
                  <EmptyState
                    icon={UtensilsCrossed}
                    title="No dishes found"
                    description={
                      menuItems.length === 0
                        ? "This restaurant does not have any menu items yet."
                        : "Try adjusting your menu search or category filter."
                    }
                  />
                ) : (
                  <div className="space-y-3">
                    {filteredItems.map((item) => {
                      const quantity = getItemQuantity(item.id);
                      return (
                        <MenuItemCard
                          key={item.id}
                          item={item}
                          quantity={quantity}
                          onAdd={() => addItem(restaurant, item)}
                          onIncrement={() => addItem(restaurant, item)}
                          onDecrement={() =>
                            updateQuantity(item.id, quantity - 1)
                          }
                        />
                      );
                    })}
                  </div>
                )}
              </div>

              {/* Sticky desktop cart */}
              <div className="hidden lg:block sticky top-24">
                <CartSummary />
              </div>
            </div>
          </>
        )}
      </main>

      {/* Sticky mobile bottom cart bar */}
      {totalItems > 0 && (
        <div className="fixed inset-x-0 bottom-0 z-30 border-t border-border bg-surface/95 p-3 backdrop-blur-sm lg:hidden">
          <div className="mx-auto flex max-w-2xl items-center justify-between gap-3">
            <div className="min-w-0">
              <p className="text-xs font-medium text-muted-foreground">
                {totalItems} {totalItems === 1 ? "item" : "items"} in cart
              </p>
              <p className="text-sm font-semibold text-foreground tabular-nums">
                {formatINR(subtotal)}
              </p>
            </div>
            <div className="flex items-center gap-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() => setDrawerOpen(true)}
              >
                <ShoppingBag className="h-3.5 w-3.5" />
                View
              </Button>
              <Button asChild size="sm">
                <Link href="/customer/checkout">
                  Checkout
                  <ArrowRight className="h-3.5 w-3.5" />
                </Link>
              </Button>
            </div>
          </div>
        </div>
      )}
    </>
  );
}

export default function RestaurantMenuPage() {
  return (
    <Suspense
      fallback={
        <>
          <div className="h-16 border-b border-border bg-surface" />
          <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 sm:px-6 space-y-5">
            <LoadingSkeleton className="h-32 w-full rounded-xl" />
            <LoadingSkeleton className="h-28 w-full rounded-xl" />
          </main>
        </>
      }
    >
      <RestaurantMenuContent />
    </Suspense>
  );
}
