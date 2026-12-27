"use client";

import { useMemo, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import {
  AlertCircle,
  ArrowLeft,
  Compass,
  Info,
  Loader2,
  MapPin,
  ShoppingBag,
} from "lucide-react";
import { CustomerNavbar } from "@/components/customer/customer-navbar";
import { OrderSummary } from "@/components/customer/order-summary";
import { useAuth } from "@/components/providers/auth-provider";
import { useCart } from "@/components/providers/cart-provider";
import { useDeliveryLocation } from "@/components/providers/location-provider";
import { EmptyState } from "@/components/shared/empty-state";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ApiError } from "@/lib/api/client";
import { createOrder } from "@/lib/api/orders";
import { formatINR, generateIdempotencyKey } from "@/lib/format";
import { saveOrderToLocalHistory } from "@/lib/orders/local-history";

interface StoredIdempotency {
  signature: string;
  key: string;
}

function idempotencyStorageKey(userId: string | undefined): string {
  return `tomato_live_checkout_idem_${userId ?? "anon"}`;
}

function readPersistedIdempotency(
  userId: string | undefined
): StoredIdempotency | null {
  if (typeof window === "undefined") return null;
  try {
    const raw = window.sessionStorage.getItem(idempotencyStorageKey(userId));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as StoredIdempotency;
    if (
      typeof parsed?.signature === "string" &&
      typeof parsed?.key === "string" &&
      parsed.key.length > 0
    ) {
      return parsed;
    }
    return null;
  } catch {
    return null;
  }
}

function writePersistedIdempotency(
  userId: string | undefined,
  entry: StoredIdempotency | null
): void {
  if (typeof window === "undefined") return;
  try {
    const storageKey = idempotencyStorageKey(userId);
    if (!entry) {
      window.sessionStorage.removeItem(storageKey);
    } else {
      window.sessionStorage.setItem(storageKey, JSON.stringify(entry));
    }
  } catch {
    // Ignore storage access errors
  }
}

export default function CheckoutPage() {
  const router = useRouter();
  const { user } = useAuth();
  const { restaurant, items, subtotal, clearCart } = useCart();
  const { location } = useDeliveryLocation();

  const [address, setAddress] = useState<string>(location.address);
  const [latitude, setLatitude] = useState<string>(String(location.latitude));
  const [longitude, setLongitude] = useState<string>(String(location.longitude));
  const [locating, setLocating] = useState(false);
  const [locationError, setLocationError] = useState<string | null>(null);

  const [submitError, setSubmitError] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [activeKeyPreview, setActiveKeyPreview] = useState<string | null>(null);

  const summaryLines = useMemo(
    () =>
      items.map((item) => ({
        id: item.menuItemId,
        name: item.name,
        quantity: item.quantity,
        unitPrice: item.price,
        vegetarian: item.vegetarian,
      })),
    [items]
  );

  function getOrCreateIdempotencyKey(signature: string): string {
    const existing = readPersistedIdempotency(user?.id);
    if (existing && existing.signature === signature) {
      return existing.key;
    }
    const nextKey = generateIdempotencyKey();
    writePersistedIdempotency(user?.id, { signature, key: nextKey });
    return nextKey;
  }

  function handleUseCurrentLocation() {
    setLocationError(null);
    if (typeof navigator === "undefined" || !navigator.geolocation) {
      setLocationError("Geolocation is not supported in this browser.");
      return;
    }

    setLocating(true);
    navigator.geolocation.getCurrentPosition(
      (position) => {
        setLatitude(position.coords.latitude.toFixed(6));
        setLongitude(position.coords.longitude.toFixed(6));
        setLocating(false);
      },
      () => {
        setLocationError(
          "Unable to read your location. You can enter coordinates manually."
        );
        setLocating(false);
      },
      { enableHighAccuracy: true, timeout: 10000 }
    );
  }

  async function handlePlaceOrder(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (isSubmitting || !restaurant || items.length === 0) return;

    setSubmitError(null);

    const trimmedAddress = address.trim();
    const parsedLat = Number(latitude);
    const parsedLng = Number(longitude);

    if (!trimmedAddress) {
      setSubmitError("Delivery address is required.");
      return;
    }
    if (
      !Number.isFinite(parsedLat) ||
      parsedLat < -90 ||
      parsedLat > 90 ||
      !Number.isFinite(parsedLng) ||
      parsedLng < -180 ||
      parsedLng > 180
    ) {
      setSubmitError("Enter valid delivery latitude and longitude coordinates.");
      return;
    }

    const payload = {
      restaurantId: restaurant.id,
      items: items.map((item) => ({
        menuItemId: item.menuItemId,
        quantity: item.quantity,
      })),
      deliveryAddress: trimmedAddress,
      deliveryLatitude: parsedLat,
      deliveryLongitude: parsedLng,
    };

    const signature = JSON.stringify(payload);
    const idempotencyKey = getOrCreateIdempotencyKey(signature);
    setActiveKeyPreview(idempotencyKey);

    setIsSubmitting(true);
    try {
      const order = await createOrder(payload, { idempotencyKey });
      // Save created order ID into this account's local browser history
      saveOrderToLocalHistory(user?.id, order.id);
      writePersistedIdempotency(user?.id, null);
      clearCart();
      router.replace(`/customer/orders/${order.id}`);
    } catch (error) {
      if (error instanceof ApiError) {
        // Keep the idempotency key on network/timeout errors so retry is safe
        if (error.code !== "NETWORK" && error.code !== "TIMEOUT") {
          writePersistedIdempotency(user?.id, null);
          setActiveKeyPreview(null);
        }
        setSubmitError(error.message);
      } else {
        setSubmitError("Unable to place your order. Please try again.");
      }
    } finally {
      setIsSubmitting(false);
    }
  }

  return (
    <>
      <CustomerNavbar />

      <main className="mx-auto w-full max-w-5xl flex-1 px-4 py-8 sm:px-6 space-y-6">
        <div className="space-y-1">
          <Link
            href={
              restaurant
                ? `/customer/restaurants/${restaurant.id}`
                : "/customer"
            }
            className="inline-flex items-center gap-1.5 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            {restaurant ? `Back to ${restaurant.name}` : "Back to restaurants"}
          </Link>
          <h1 className="text-2xl font-semibold tracking-tight text-foreground pt-1">
            Checkout
          </h1>
          <p className="text-sm text-muted-foreground">
            Confirm your delivery details and submit your order.
          </p>
        </div>

        {user?.role !== "CUSTOMER" && (
          <Alert>
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-muted-foreground" />
            <AlertDescription>
              Signed in as{" "}
              <span className="font-semibold text-foreground">{user?.role}</span>.
              Order creation requires a{" "}
              <span className="font-semibold text-foreground">CUSTOMER</span>{" "}
              account; the backend enforces this rule.
            </AlertDescription>
          </Alert>
        )}

        {!restaurant || items.length === 0 ? (
          <EmptyState
            icon={ShoppingBag}
            title="Your cart is empty"
            description="Add items from a restaurant menu before proceeding to checkout."
            action={
              <Button asChild>
                <Link href="/customer">Browse restaurants</Link>
              </Button>
            }
          />
        ) : (
          <form
            onSubmit={handlePlaceOrder}
            className="grid gap-6 lg:grid-cols-[1fr_360px] items-start"
          >
            <div className="space-y-5">
              {submitError && (
                <Alert variant="destructive">
                  <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
                  <AlertDescription>{submitError}</AlertDescription>
                </Alert>
              )}

              {/* Delivery details */}
              <section className="rounded-xl border border-border bg-surface p-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-3">
                  <div className="flex items-center gap-2">
                    <MapPin className="h-4 w-4 text-primary" />
                    <h2 className="text-sm font-semibold text-foreground">
                      Delivery details
                    </h2>
                  </div>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={handleUseCurrentLocation}
                    disabled={locating || isSubmitting}
                  >
                    {locating ? (
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <Compass className="h-3.5 w-3.5" />
                    )}
                    Use current location
                  </Button>
                </div>

                {locationError && (
                  <p className="text-xs font-medium text-destructive">
                    {locationError}
                  </p>
                )}

                <div className="space-y-1.5">
                  <Label htmlFor="delivery-address">Delivery address</Label>
                  <Input
                    id="delivery-address"
                    value={address}
                    onChange={(event) => setAddress(event.target.value)}
                    placeholder="House / flat number, street, landmark, PIN"
                    disabled={isSubmitting}
                    required
                  />
                </div>

                <div className="grid gap-4 sm:grid-cols-2">
                  <div className="space-y-1.5">
                    <Label htmlFor="delivery-latitude">Latitude</Label>
                    <Input
                      id="delivery-latitude"
                      type="number"
                      step="any"
                      value={latitude}
                      onChange={(event) => setLatitude(event.target.value)}
                      disabled={isSubmitting}
                      required
                    />
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="delivery-longitude">Longitude</Label>
                    <Input
                      id="delivery-longitude"
                      type="number"
                      step="any"
                      value={longitude}
                      onChange={(event) => setLongitude(event.target.value)}
                      disabled={isSubmitting}
                      required
                    />
                  </div>
                </div>
              </section>

              {/* Payment status info */}
              <section className="rounded-xl border border-border bg-surface p-5 space-y-2">
                <div className="flex items-center gap-2">
                  <Info className="h-4 w-4 text-primary" />
                  <h2 className="text-sm font-semibold text-foreground">
                    Payment & idempotency
                  </h2>
                </div>
                <p className="text-xs leading-relaxed text-muted-foreground">
                  Orders are created with payment status{" "}
                  <span className="font-semibold text-foreground">PENDING</span>.
                  For local testing, complete signed payment webhooks via Swagger
                  (<span className="font-mono">/docs</span>). The backend computes
                  and returns the authoritative order total.
                </p>
                {activeKeyPreview && (
                  <p className="pt-1 font-mono text-[11px] text-muted-foreground break-all">
                    Active Idempotency-Key: {activeKeyPreview}
                  </p>
                )}
              </section>
            </div>

            {/* Order summary & submit */}
            <div className="space-y-4 lg:sticky lg:top-24">
              <OrderSummary
                restaurantName={restaurant.name}
                restaurantAddress={restaurant.address}
                lines={summaryLines}
                total={subtotal}
                totalLabel="Provisional subtotal"
                note="Final order total is calculated server-side from stored menu prices."
              />

              <Button
                type="submit"
                size="lg"
                className="w-full"
                disabled={isSubmitting || user?.role !== "CUSTOMER"}
              >
                {isSubmitting ? (
                  <>
                    <Loader2 className="h-4 w-4 animate-spin" />
                    Placing order…
                  </>
                ) : (
                  `Place Order · ${formatINR(subtotal)}`
                )}
              </Button>
            </div>
          </form>
        )}
      </main>
    </>
  );
}
