"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  AlertCircle,
  CheckCircle2,
  Clock,
  Info,
  Loader2,
  MapPin,
  RefreshCw,
  Search,
  Store,
} from "lucide-react";
import { useAuth } from "@/components/providers/auth-provider";
import { OrderStatusBadge } from "@/components/shared/order-status-badge";
import { PaymentStatusBadge } from "@/components/shared/payment-status-badge";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ApiError } from "@/lib/api/client";
import { getOrderById, updateOrderStatus } from "@/lib/api/orders";
import { getRestaurants } from "@/lib/api/restaurants";
import {
  formatDateTime,
  formatINR,
  formatOrderCode,
  formatRelativeTime,
} from "@/lib/format";
import {
  getLocalOrderHistory,
  isValidUuid,
  saveOrderToLocalHistory,
} from "@/lib/orders/local-history";
import { cn } from "@/lib/utils";
import type { Order, OrderStatus, Restaurant } from "@/types/ordering";

export default function RestaurantDashboardPage() {
  const { user } = useAuth();
  const isRestaurantRole = user?.role === "RESTAURANT";

  const [ownedRestaurant, setOwnedRestaurant] = useState<Restaurant | null>(
    null
  );
  const [profileLoading, setProfileLoading] = useState(true);
  const [profileError, setProfileError] = useState<string | null>(null);

  const [lookupId, setLookupId] = useState("");
  const [lookupLoading, setLookupLoading] = useState(false);
  const [lookupError, setLookupError] = useState<string | null>(null);

  const [activeOrder, setActiveOrder] = useState<Order | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);
  const [updatingStatus, setUpdatingStatus] = useState(false);
  const [recentIds, setRecentIds] = useState<string[]>([]);

  const loadOwnedProfile = useCallback(async () => {
    if (!user?.id || !isRestaurantRole) {
      setOwnedRestaurant(null);
      setProfileLoading(false);
      return;
    }

    setProfileLoading(true);
    setProfileError(null);
    try {
      const list = await getRestaurants();
      const match = list.find((item) => item.ownerId === user.id) ?? null;
      setOwnedRestaurant(match);
    } catch (err) {
      setProfileError(
        err instanceof ApiError
          ? err.message
          : "Unable to load restaurant profile."
      );
    } finally {
      setProfileLoading(false);
    }
  }, [user, isRestaurantRole]);

  useEffect(() => {
    const id = setTimeout(() => {
      void loadOwnedProfile();
    }, 0);
    return () => clearTimeout(id);
  }, [loadOwnedProfile]);

  useEffect(() => {
    let active = true;
    queueMicrotask(() => {
      if (!active) return;
      if (!user?.id) {
        setRecentIds([]);
        return;
      }
      setRecentIds(getLocalOrderHistory(user.id).map((entry) => entry.id));
    });
    return () => {
      active = false;
    };
  }, [user?.id]);

  async function fetchOrder(idToLoad: string) {
    setLookupError(null);
    setActionError(null);
    setActionSuccess(null);

    const trimmed = idToLoad.trim();
    if (!trimmed) {
      setLookupError("Enter an order UUID to look up.");
      return;
    }
    if (!isValidUuid(trimmed)) {
      setLookupError("Enter a valid order UUID.");
      return;
    }

    setLookupLoading(true);
    try {
      const order = await getOrderById(trimmed);
      setActiveOrder(order);
      saveOrderToLocalHistory(user?.id, order.id);
      setRecentIds(getLocalOrderHistory(user?.id).map((entry) => entry.id));
    } catch (err) {
      setActiveOrder(null);
      setLookupError(
        err instanceof ApiError
          ? err.message
          : "Unable to retrieve that order from the backend."
      );
    } finally {
      setLookupLoading(false);
    }
  }

  function handleLookupSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    fetchOrder(lookupId);
  }

  async function handleTransition(nextStatus: OrderStatus) {
    if (!activeOrder || updatingStatus) return;
    setActionError(null);
    setActionSuccess(null);
    setUpdatingStatus(true);
    try {
      const updated = await updateOrderStatus(activeOrder.id, nextStatus);
      setActiveOrder(updated);
      setActionSuccess(
        nextStatus === "ACCEPTED"
          ? "Order accepted. It is now in preparation."
          : "Order marked READY. Asynchronous rider dispatch has been triggered."
      );
    } catch (err) {
      setActionError(
        err instanceof ApiError
          ? err.message
          : "Could not update order status."
      );
    } finally {
      setUpdatingStatus(false);
    }
  }

  const isOwnedOrder =
    Boolean(ownedRestaurant) &&
    Boolean(activeOrder) &&
    activeOrder?.restaurantId === ownedRestaurant?.id;

  const canAccept =
    isRestaurantRole && isOwnedOrder && activeOrder?.status === "PLACED";
  const isPaid = activeOrder?.paymentStatus === "PAID";
  const canMarkReady =
    isRestaurantRole && isOwnedOrder && activeOrder?.status === "ACCEPTED";

  return (
    <div className="mx-auto max-w-4xl space-y-6">
      {/* Header */}
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-foreground">
          {ownedRestaurant?.name ?? "Restaurant Order Lookup"}
        </h1>
        <p className="text-sm text-muted-foreground">
          Retrieve orders by ID, accept paid orders, and mark accepted orders
          ready for pickup.
        </p>
      </div>

      {!isRestaurantRole && (
        <Alert variant="destructive">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
          <AlertDescription>
            Signed in as{" "}
            <span className="font-semibold text-foreground">{user?.role}</span>.
            Restaurant operations require an authenticated{" "}
            <span className="font-semibold text-foreground">RESTAURANT</span>{" "}
            account. All authorization and state transitions are enforced by the
            backend.
          </AlertDescription>
        </Alert>
      )}

      {isRestaurantRole && !profileLoading && profileError && (
        <Alert variant="destructive">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
          <AlertDescription>{profileError}</AlertDescription>
        </Alert>
      )}

      {isRestaurantRole &&
        !profileLoading &&
        !profileError &&
        !ownedRestaurant && (
          <Alert>
            <Store className="mt-0.5 h-4 w-4 shrink-0 text-muted-foreground" />
            <AlertDescription>
              This account does not have an active restaurant profile linked to
              it. Public registration does not provision restaurant profiles;
              for local demos, create a restaurant actor via Swagger{" "}
              <span className="font-mono">POST /api/eval/actors</span>.
            </AlertDescription>
          </Alert>
        )}

      {/* Backend limitations note */}
      <Alert>
        <Info className="mt-0.5 h-4 w-4 shrink-0 text-muted-foreground" />
        <AlertDescription>
          The backend does not expose a restaurant order inbox (
          <span className="font-mono">GET /api/orders</span>). Look up orders by
          UUID using{" "}
          <span className="font-mono">GET /api/orders/&#123;id&#125;</span>.
          Use Swagger (<span className="font-mono">/docs</span>) for signed
          payment webhooks and rider operations.
        </AlertDescription>
      </Alert>

      {/* Order lookup form */}
      <section className="rounded-xl border border-border bg-surface p-5 space-y-4">
        <div className="space-y-1">
          <Label htmlFor="restaurant-order-id">Look up order by ID</Label>
          <p className="text-xs text-muted-foreground">
            Paste the order UUID created by a customer to inspect and manage its
            status.
          </p>
        </div>

        <form
          onSubmit={handleLookupSubmit}
          className="flex flex-col gap-2.5 sm:flex-row"
        >
          <Input
            id="restaurant-order-id"
            value={lookupId}
            onChange={(event) => {
              setLookupId(event.target.value);
              if (lookupError) setLookupError(null);
            }}
            placeholder="e.g. 44444444-4444-4444-4444-444444444444"
            className="font-mono text-xs sm:text-sm"
            disabled={lookupLoading}
          />
          <Button type="submit" disabled={lookupLoading} className="shrink-0">
            {lookupLoading ? (
              <>
                <Loader2 className="h-4 w-4 animate-spin" />
                Loading…
              </>
            ) : (
              <>
                <Search className="h-4 w-4" />
                Fetch Order
              </>
            )}
          </Button>
        </form>

        {recentIds.length > 0 && (
          <div className="space-y-1.5 pt-1">
            <p className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
              Recent lookups on this device (this account only)
            </p>
            <div className="flex flex-wrap gap-2">
              {recentIds.slice(0, 5).map((id) => (
                <button
                  key={id}
                  type="button"
                  onClick={() => {
                    setLookupId(id);
                    fetchOrder(id);
                  }}
                  className="rounded-md border border-border bg-background px-2.5 py-1 font-mono text-[11px] text-muted-foreground transition-colors hover:border-primary/40 hover:text-foreground cursor-pointer"
                >
                  {formatOrderCode(id)}
                </button>
              ))}
            </div>
          </div>
        )}

        {lookupError && (
          <Alert variant="destructive">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
            <AlertDescription>{lookupError}</AlertDescription>
          </Alert>
        )}
      </section>

      {/* Active order detail & actions */}
      {activeOrder && (
        <section className="rounded-xl border border-border bg-surface p-5 space-y-5">
          <div className="flex flex-wrap items-start justify-between gap-3 border-b border-border pb-4">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="text-lg font-semibold text-foreground">
                  Order {formatOrderCode(activeOrder.id)}
                </h2>
                <OrderStatusBadge status={activeOrder.status} />
                <PaymentStatusBadge status={activeOrder.paymentStatus} />
              </div>
              <p className="flex items-center gap-1.5 text-xs text-muted-foreground">
                <Clock className="h-3.5 w-3.5" />
                Placed {formatDateTime(activeOrder.createdAt)} (
                {formatRelativeTime(activeOrder.createdAt)})
              </p>
              <p className="font-mono text-[11px] text-muted-foreground break-all">
                ID: {activeOrder.id}
              </p>
            </div>

            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => fetchOrder(activeOrder.id)}
              disabled={lookupLoading || updatingStatus}
            >
              <RefreshCw
                className={cn("h-3.5 w-3.5", lookupLoading && "animate-spin")}
              />
              Refresh
            </Button>
          </div>

          {actionError && (
            <Alert variant="destructive">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
              <AlertDescription>{actionError}</AlertDescription>
            </Alert>
          )}

          {actionSuccess && (
            <Alert variant="success">
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-success" />
              <AlertDescription>{actionSuccess}</AlertDescription>
            </Alert>
          )}

          <div className="space-y-2">
            <p className="text-xs font-semibold uppercase tracking-wider text-muted-foreground">
              Items
            </p>
            <ul className="divide-y divide-border/80 rounded-lg border border-border bg-background px-3.5">
              {activeOrder.items.map((item) => (
                <li
                  key={item.id}
                  className="flex items-center justify-between gap-3 py-2.5 text-sm"
                >
                  <span className="text-foreground">
                    <span className="font-semibold tabular-nums">
                      {item.quantity}×
                    </span>{" "}
                    {item.itemName}
                  </span>
                  <span className="text-muted-foreground tabular-nums">
                    {formatINR(item.unitPrice * item.quantity)}
                  </span>
                </li>
              ))}
            </ul>
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
            <div className="rounded-lg border border-border bg-background p-3.5 space-y-1">
              <p className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                Authoritative total
              </p>
              <p className="text-base font-semibold text-foreground tabular-nums">
                {formatINR(activeOrder.total)}
              </p>
            </div>

            <div className="rounded-lg border border-border bg-background p-3.5 space-y-1">
              <p className="flex items-center gap-1.5 text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                <MapPin className="h-3.5 w-3.5" />
                Delivery address
              </p>
              <p className="text-xs text-foreground">
                {activeOrder.deliveryAddress}
              </p>
            </div>
          </div>

          {!isOwnedOrder && isRestaurantRole && ownedRestaurant && (
            <Alert variant="destructive">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
              <AlertDescription>
                This order belongs to a different restaurant. Actions are
                disabled.
              </AlertDescription>
            </Alert>
          )}

          {/* Allowed restaurant transitions only */}
          {canAccept && (
            <div className="flex flex-col gap-2 pt-2 border-t border-border sm:flex-row sm:items-center sm:justify-between">
              <p className="text-xs text-muted-foreground">
                {isPaid
                  ? "Payment confirmed. You can accept this order to begin preparation."
                  : "Unpaid order: payment status must be PAID before accepting."}
              </p>
              <Button
                type="button"
                disabled={!isPaid || updatingStatus}
                onClick={() => handleTransition("ACCEPTED")}
              >
                {updatingStatus ? (
                  <>
                    <Loader2 className="h-4 w-4 animate-spin" />
                    Accepting…
                  </>
                ) : (
                  "Accept Order"
                )}
              </Button>
            </div>
          )}

          {canMarkReady && (
            <div className="flex flex-col gap-2 pt-2 border-t border-border sm:flex-row sm:items-center sm:justify-between">
              <p className="text-xs text-muted-foreground">
                Mark this order ready to enqueue asynchronous rider dispatch.
              </p>
              <Button
                type="button"
                disabled={updatingStatus}
                onClick={() => handleTransition("READY")}
              >
                {updatingStatus ? (
                  <>
                    <Loader2 className="h-4 w-4 animate-spin" />
                    Updating…
                  </>
                ) : (
                  "Mark Ready"
                )}
              </Button>
            </div>
          )}

          {isOwnedOrder &&
            activeOrder.status !== "PLACED" &&
            activeOrder.status !== "ACCEPTED" && (
              <p className="border-t border-border pt-3 text-xs text-muted-foreground">
                No further restaurant actions are available for status{" "}
                <span className="font-semibold text-foreground">
                  {activeOrder.status}
                </span>
                . Pickup and delivery transitions are performed by the assigned
                rider (via Swagger <span className="font-mono">/docs</span>).
              </p>
            )}
        </section>
      )}
    </div>
  );
}
