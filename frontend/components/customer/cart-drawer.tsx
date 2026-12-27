"use client";

import { useEffect } from "react";
import Link from "next/link";
import { ArrowRight, ShoppingBag, Trash2, X } from "lucide-react";
import { useCart } from "@/components/providers/cart-provider";
import { QuantitySelector } from "@/components/shared/quantity-selector";
import { VegIndicator } from "@/components/shared/veg-indicator";
import { Button } from "@/components/ui/button";
import { formatINR } from "@/lib/format";

export function CartDrawer() {
  const {
    restaurant,
    items,
    totalItems,
    subtotal,
    isDrawerOpen,
    setDrawerOpen,
    updateQuantity,
    removeItem,
    clearCart,
  } = useCart();

  useEffect(() => {
    if (!isDrawerOpen) return;
    function handleKey(event: KeyboardEvent) {
      if (event.key === "Escape") setDrawerOpen(false);
    }
    window.addEventListener("keydown", handleKey);
    return () => window.removeEventListener("keydown", handleKey);
  }, [isDrawerOpen, setDrawerOpen]);

  if (!isDrawerOpen) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex justify-end"
      role="dialog"
      aria-modal="true"
      aria-label="Shopping cart"
    >
      <div
        className="absolute inset-0 bg-black/45 backdrop-blur-[1px]"
        onClick={() => setDrawerOpen(false)}
        aria-hidden="true"
      />

      <div className="relative z-10 flex h-full w-full max-w-md flex-col border-l border-border bg-surface shadow-card">
        <div className="flex items-center justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2">
            <ShoppingBag className="h-4 w-4 text-primary" />
            <h2 className="text-base font-semibold text-foreground">
              Your cart
            </h2>
            <span className="rounded-full bg-secondary px-2 py-0.5 text-xs font-medium text-muted-foreground tabular-nums">
              {totalItems}
            </span>
          </div>
          <button
            type="button"
            onClick={() => setDrawerOpen(false)}
            className="rounded-lg p-1.5 text-muted-foreground transition-colors hover:bg-secondary hover:text-foreground cursor-pointer"
            aria-label="Close cart"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto px-5 py-4">
          {items.length === 0 || !restaurant ? (
            <div className="flex h-full flex-col items-center justify-center text-center py-12">
              <div className="mb-3 flex h-12 w-12 items-center justify-center rounded-full bg-secondary text-muted-foreground">
                <ShoppingBag className="h-5 w-5" />
              </div>
              <p className="text-sm font-semibold text-foreground">
                Your cart is empty
              </p>
              <p className="mt-1 max-w-xs text-xs text-muted-foreground">
                Explore Bengaluru restaurants and add dishes to begin your order.
              </p>
              <Button
                asChild
                variant="outline"
                size="sm"
                className="mt-5"
                onClick={() => setDrawerOpen(false)}
              >
                <Link href="/customer">Browse restaurants</Link>
              </Button>
            </div>
          ) : (
            <div className="space-y-4">
              <div className="rounded-xl border border-border bg-background p-3.5">
                <div className="flex items-start justify-between gap-3">
                  <div>
                    <p className="text-xs font-medium uppercase tracking-wider text-muted-foreground">
                      Ordering from
                    </p>
                    <Link
                      href={`/customer/restaurants/${restaurant.id}`}
                      onClick={() => setDrawerOpen(false)}
                      className="mt-0.5 block text-sm font-semibold text-foreground hover:text-primary"
                    >
                      {restaurant.name}
                    </Link>
                    <p className="text-xs text-muted-foreground">
                      {restaurant.address}
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={clearCart}
                    className="text-xs font-medium text-muted-foreground hover:text-destructive transition-colors cursor-pointer"
                  >
                    Clear
                  </button>
                </div>
              </div>

              <ul className="divide-y divide-border">
                {items.map((item) => (
                  <li key={item.menuItemId} className="py-3.5">
                    <div className="flex items-start justify-between gap-3">
                      <div className="min-w-0 flex-1 space-y-1">
                        <div className="flex items-center gap-2">
                          <VegIndicator vegetarian={item.vegetarian} />
                          <p className="text-sm font-medium text-foreground truncate">
                            {item.name}
                          </p>
                        </div>
                        <p className="text-xs text-muted-foreground tabular-nums">
                          {formatINR(item.price)} each
                        </p>
                      </div>

                      <div className="flex flex-col items-end gap-2">
                        <span className="text-sm font-semibold text-foreground tabular-nums">
                          {formatINR(item.price * item.quantity)}
                        </span>
                        <div className="flex items-center gap-1.5">
                          <QuantitySelector
                            size="sm"
                            itemName={item.name}
                            value={item.quantity}
                            onIncrement={() =>
                              updateQuantity(item.menuItemId, item.quantity + 1)
                            }
                            onDecrement={() =>
                              updateQuantity(item.menuItemId, item.quantity - 1)
                            }
                          />
                          <button
                            type="button"
                            onClick={() => removeItem(item.menuItemId)}
                            className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-muted-foreground transition-colors hover:bg-primary-soft hover:text-destructive cursor-pointer"
                            aria-label={`Remove ${item.name}`}
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      </div>
                    </div>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>

        {items.length > 0 && restaurant && (
          <div className="border-t border-border bg-background px-5 py-4 space-y-3">
            <div className="flex items-center justify-between text-sm">
              <span className="text-muted-foreground">Provisional subtotal</span>
              <span className="font-semibold text-foreground tabular-nums">
                {formatINR(subtotal)}
              </span>
            </div>
            <p className="text-[11px] leading-relaxed text-muted-foreground">
              Final total is calculated and confirmed by the backend when you
              place your order.
            </p>
            <Button
              asChild
              size="lg"
              className="w-full"
              onClick={() => setDrawerOpen(false)}
            >
              <Link href="/customer/checkout">
                Proceed to checkout
                <ArrowRight className="h-4 w-4" />
              </Link>
            </Button>
          </div>
        )}
      </div>
    </div>
  );
}
