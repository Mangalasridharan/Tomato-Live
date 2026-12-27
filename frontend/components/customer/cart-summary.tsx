"use client";

import Link from "next/link";
import { ArrowRight, ShoppingBag } from "lucide-react";
import { useCart } from "@/components/providers/cart-provider";
import { QuantitySelector } from "@/components/shared/quantity-selector";
import { VegIndicator } from "@/components/shared/veg-indicator";
import { Button } from "@/components/ui/button";
import { formatINR } from "@/lib/format";

export function CartSummary() {
  const {
    restaurant,
    items,
    totalItems,
    subtotal,
    updateQuantity,
    clearCart,
  } = useCart();

  return (
    <aside className="rounded-xl border border-border bg-surface p-5 shadow-card">
      <div className="flex items-center justify-between border-b border-border pb-3.5">
        <div className="flex items-center gap-2">
          <ShoppingBag className="h-4 w-4 text-primary" />
          <h2 className="text-sm font-semibold text-foreground">Your cart</h2>
        </div>
        {items.length > 0 && (
          <button
            type="button"
            onClick={clearCart}
            className="text-xs font-medium text-muted-foreground transition-colors hover:text-destructive cursor-pointer"
          >
            Clear
          </button>
        )}
      </div>

      {items.length === 0 || !restaurant ? (
        <div className="py-8 text-center">
          <p className="text-sm font-medium text-foreground">No items added</p>
          <p className="mt-1 text-xs text-muted-foreground">
            Add dishes from the menu to build your order.
          </p>
        </div>
      ) : (
        <div className="mt-4 space-y-4">
          <div className="text-xs text-muted-foreground">
            From{" "}
            <span className="font-semibold text-foreground">
              {restaurant.name}
            </span>
          </div>

          <ul className="space-y-3 max-h-[300px] overflow-y-auto pr-1">
            {items.map((item) => (
              <li
                key={item.menuItemId}
                className="flex items-center justify-between gap-3"
              >
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-1.5">
                    <VegIndicator vegetarian={item.vegetarian} />
                    <span className="truncate text-xs font-medium text-foreground">
                      {item.name}
                    </span>
                  </div>
                  <p className="mt-0.5 text-[11px] text-muted-foreground tabular-nums">
                    {formatINR(item.price * item.quantity)}
                  </p>
                </div>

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
              </li>
            ))}
          </ul>

          <div className="border-t border-border pt-3.5 space-y-2">
            <div className="flex items-center justify-between text-xs text-muted-foreground">
              <span>Items</span>
              <span className="tabular-nums">{totalItems}</span>
            </div>
            <div className="flex items-center justify-between text-sm font-semibold text-foreground">
              <span>Provisional subtotal</span>
              <span className="tabular-nums">{formatINR(subtotal)}</span>
            </div>
            <p className="text-[11px] text-muted-foreground">
              Final total is verified by the backend on placement.
            </p>
          </div>

          <Button asChild size="lg" className="w-full">
            <Link href="/customer/checkout">
              Checkout
              <ArrowRight className="h-4 w-4" />
            </Link>
          </Button>
        </div>
      )}
    </aside>
  );
}
