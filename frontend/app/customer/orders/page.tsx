"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import {
  AlertCircle,
  ClipboardList,
  Info,
  Loader2,
  RefreshCw,
  Search,
  Trash2,
} from "lucide-react";
import { CustomerNavbar } from "@/components/customer/customer-navbar";
import { OrderCard } from "@/components/customer/order-card";
import { useAuth } from "@/components/providers/auth-provider";
import { EmptyState } from "@/components/shared/empty-state";
import { OrderCardSkeleton } from "@/components/shared/loading-skeleton";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ApiError } from "@/lib/api/client";
import { getOrderById } from "@/lib/api/orders";
import { getRestaurants } from "@/lib/api/restaurants";
import {
  getLocalOrderHistory,
  isValidUuid,
  removeOrderFromLocalHistory,
  saveOrderToLocalHistory,
} from "@/lib/orders/local-history";
import { cn } from "@/lib/utils";
import type { Order } from "@/types/ordering";

interface LoadedLocalOrder {
  id: string;
  order: Order | null;
  error: string | null;
}

export default function CustomerOrdersPage() {
  const router = useRouter();
  const { user } = useAuth();

  const [lookupId, setLookupId] = useState("");
  const [lookupError, setLookupError] = useState<string | null>(null);
  const [lookingUp, setLookingUp] = useState(false);

  const [entries, setEntries] = useState<LoadedLocalOrder[]>([]);
  const [restaurantNames, setRestaurantNames] = useState<Record<string, string>>(
    {}
  );
  const [loading, setLoading] = useState(true);

  const loadLocalOrders = useCallback(async () => {
    if (!user?.id) {
      setEntries([]);
      setLoading(false);
      return;
    }

    setLoading(true);
    const localIds = getLocalOrderHistory(user.id);
    if (localIds.length === 0) {
      setEntries([]);
      setLoading(false);
      return;
    }

    try {
      const restaurants = await getRestaurants();
      setRestaurantNames(
        Object.fromEntries(restaurants.map((r) => [r.id, r.name]))
      );
    } catch {
      // Optional enrichment only; orders still render with their order code
    }

    const results = await Promise.all(
      localIds.map(async ({ id }): Promise<LoadedLocalOrder> => {
        try {
          const order = await getOrderById(id);
          return { id, order, error: null };
        } catch (err) {
          return {
            id,
            order: null,
            error:
              err instanceof ApiError
                ? err.message
                : "Unable to load this order from the server.",
          };
        }
      })
    );

    setEntries(results);
    setLoading(false);
  }, [user]);

  useEffect(() => {
    const id = setTimeout(() => {
      void loadLocalOrders();
    }, 0);
    return () => clearTimeout(id);
  }, [loadLocalOrders]);

  async function handleLookup(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setLookupError(null);

    const trimmed = lookupId.trim();
    if (!trimmed) {
      setLookupError("Enter an order UUID to look up.");
      return;
    }
    if (!isValidUuid(trimmed)) {
      setLookupError("Enter a valid order UUID.");
      return;
    }

    setLookingUp(true);
    try {
      const order = await getOrderById(trimmed);
      saveOrderToLocalHistory(user?.id, order.id);
      router.push(`/customer/orders/${order.id}`);
    } catch (err) {
      setLookupError(
        err instanceof ApiError
          ? err.message
          : "Unable to find an order with that ID."
      );
    } finally {
      setLookingUp(false);
    }
  }

  function handleRemoveLocal(orderId: string) {
    removeOrderFromLocalHistory(user?.id, orderId);
    setEntries((prev) => prev.filter((entry) => entry.id !== orderId));
  }

  return (
    <>
      <CustomerNavbar />

      <main className="mx-auto w-full max-w-4xl flex-1 px-4 py-8 sm:px-6 space-y-6">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-foreground">
            My Orders
          </h1>
          <p className="text-sm text-muted-foreground">
            Look up any order you own by ID or revisit orders created on this
            device.
          </p>
        </div>

        {/* Order lookup form */}
        <section className="rounded-xl border border-border bg-surface p-5 space-y-3">
          <div className="space-y-1">
            <Label htmlFor="lookup-order-id">Look up order by ID</Label>
            <p className="text-xs text-muted-foreground">
              Fetches the latest status directly from{" "}
              <span className="font-mono">GET /api/orders/&#123;id&#125;</span>.
            </p>
          </div>

          <form
            onSubmit={handleLookup}
            className="flex flex-col gap-2.5 sm:flex-row"
          >
            <Input
              id="lookup-order-id"
              value={lookupId}
              onChange={(event) => {
                setLookupId(event.target.value);
                if (lookupError) setLookupError(null);
              }}
              placeholder="e.g. 44444444-4444-4444-4444-444444444444"
              className="font-mono text-xs sm:text-sm"
              disabled={lookingUp}
            />
            <Button type="submit" disabled={lookingUp} className="shrink-0">
              {lookingUp ? (
                <>
                  <Loader2 className="h-4 w-4 animate-spin" />
                  Looking up…
                </>
              ) : (
                <>
                  <Search className="h-4 w-4" />
                  Open Order
                </>
              )}
            </Button>
          </form>

          {lookupError && (
            <Alert variant="destructive">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
              <AlertDescription>{lookupError}</AlertDescription>
            </Alert>
          )}
        </section>

        {/* Account-specific local order history */}
        <section className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="space-y-0.5">
              <h2 className="text-base font-semibold text-foreground">
                Recent orders on this device
              </h2>
              <p className="flex items-center gap-1.5 text-xs text-muted-foreground">
                <Info className="h-3.5 w-3.5 shrink-0" />
                Local history for{" "}
                <span className="font-medium text-foreground">
                  {user?.email ?? "this account"}
                </span>{" "}
                only. The backend does not expose a collection{" "}
                <span className="font-mono">GET /api/orders</span> endpoint.
              </p>
            </div>

            {entries.length > 0 && (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={loadLocalOrders}
                disabled={loading}
              >
                <RefreshCw
                  className={cn("h-3.5 w-3.5", loading && "animate-spin")}
                />
                Refresh
              </Button>
            )}
          </div>

          {loading ? (
            <div className="space-y-4">
              <OrderCardSkeleton />
              <OrderCardSkeleton />
            </div>
          ) : entries.length === 0 ? (
            <EmptyState
              icon={ClipboardList}
              title="No local orders for this account"
              description="Orders you create on this device or look up by ID will appear here and refresh from the backend."
              action={
                <Button asChild size="sm">
                  <Link href="/customer">Browse restaurants</Link>
                </Button>
              }
            />
          ) : (
            <div className="space-y-4">
              {entries.map((entry) =>
                entry.order ? (
                  <div key={entry.id} className="space-y-1.5">
                    <OrderCard
                      order={entry.order}
                      restaurantName={restaurantNames[entry.order.restaurantId]}
                    />
                  </div>
                ) : (
                  <div
                    key={entry.id}
                    className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-primary-soft-border bg-primary-soft p-4"
                  >
                    <div className="space-y-0.5 min-w-0">
                      <p className="font-mono text-xs font-medium text-foreground break-all">
                        {entry.id}
                      </p>
                      <p className="text-xs text-destructive-text">
                        {entry.error}
                      </p>
                    </div>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() => handleRemoveLocal(entry.id)}
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                      Remove
                    </Button>
                  </div>
                )
              )}
            </div>
          )}
        </section>
      </main>
    </>
  );
}
