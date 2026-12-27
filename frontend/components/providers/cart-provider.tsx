"use client";

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import { ConfirmationDialog } from "@/components/shared/confirmation-dialog";
import type { CartItem, CartState, MenuItem, Restaurant } from "@/types/ordering";

const CART_STORAGE_KEY = "tomato_live_cart_v1";

type CartRestaurantSummary = NonNullable<CartState["restaurant"]>;

interface PendingReplacement {
  restaurant: CartRestaurantSummary;
  item: MenuItem;
}

interface CartContextValue {
  restaurant: CartState["restaurant"];
  items: CartItem[];
  totalItems: number;
  subtotal: number;
  isDrawerOpen: boolean;
  setDrawerOpen: (open: boolean) => void;
  addItem: (restaurant: Restaurant | CartRestaurantSummary, item: MenuItem) => void;
  removeItem: (menuItemId: string) => void;
  updateQuantity: (menuItemId: string, quantity: number) => void;
  getItemQuantity: (menuItemId: string) => number;
  clearCart: () => void;
}

const EMPTY_CART: CartState = {
  restaurant: null,
  items: [],
};

const CartContext = createContext<CartContextValue | null>(null);

function toRestaurantSummary(
  restaurant: Restaurant | CartRestaurantSummary
): CartRestaurantSummary {
  return {
    id: restaurant.id,
    name: restaurant.name,
    address: restaurant.address,
  };
}

function toCartItem(item: MenuItem, quantity = 1): CartItem {
  return {
    menuItemId: item.id,
    name: item.name,
    price: item.price,
    quantity,
    vegetarian: item.vegetarian,
    imageUrl: item.imageUrl,
    category: item.category,
  };
}

export function CartProvider({ children }: { children: ReactNode }) {
  const [cart, setCart] = useState<CartState>(EMPTY_CART);
  const [hydrated, setHydrated] = useState(false);
  const [isDrawerOpen, setDrawerOpen] = useState(false);
  const [pendingReplacement, setPendingReplacement] =
    useState<PendingReplacement | null>(null);

  useEffect(() => {
    let active = true;
    queueMicrotask(() => {
      if (!active) return;
      try {
        const raw = window.localStorage.getItem(CART_STORAGE_KEY);
        if (raw) {
          const parsed = JSON.parse(raw) as CartState;
          if (parsed && Array.isArray(parsed.items)) {
            setCart({
              restaurant: parsed.restaurant ?? null,
              items: parsed.items,
            });
          }
        }
      } catch {
        // Ignore invalid stored cart
      } finally {
        setHydrated(true);
      }
    });
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (!hydrated) return;
    try {
      window.localStorage.setItem(CART_STORAGE_KEY, JSON.stringify(cart));
    } catch {
      // Ignore storage access errors
    }
  }, [cart, hydrated]);

  const addItem = useCallback(
    (restaurant: Restaurant | CartRestaurantSummary, item: MenuItem) => {
      if (!item.available) return;
      const summary = toRestaurantSummary(restaurant);

      setCart((current) => {
        if (
          current.restaurant &&
          current.items.length > 0 &&
          current.restaurant.id !== summary.id
        ) {
          setPendingReplacement({ restaurant: summary, item });
          return current;
        }

        const existingIndex = current.items.findIndex(
          (entry) => entry.menuItemId === item.id
        );
        if (existingIndex === -1) {
          return {
            restaurant: summary,
            items: [...current.items, toCartItem(item, 1)],
          };
        }
        const nextItems = [...current.items];
        nextItems[existingIndex] = {
          ...nextItems[existingIndex],
          quantity: nextItems[existingIndex].quantity + 1,
        };
        return { restaurant: summary, items: nextItems };
      });
    },
    []
  );

  const confirmReplaceCart = useCallback(() => {
    if (!pendingReplacement) return;
    setCart({
      restaurant: pendingReplacement.restaurant,
      items: [toCartItem(pendingReplacement.item, 1)],
    });
    setPendingReplacement(null);
  }, [pendingReplacement]);

  const cancelReplaceCart = useCallback(() => {
    setPendingReplacement(null);
  }, []);

  const removeItem = useCallback((menuItemId: string) => {
    setCart((current) => {
      const nextItems = current.items.filter(
        (entry) => entry.menuItemId !== menuItemId
      );
      return {
        restaurant: nextItems.length > 0 ? current.restaurant : null,
        items: nextItems,
      };
    });
  }, []);

  const updateQuantity = useCallback((menuItemId: string, quantity: number) => {
    setCart((current) => {
      if (quantity <= 0) {
        const nextItems = current.items.filter(
          (entry) => entry.menuItemId !== menuItemId
        );
        return {
          restaurant: nextItems.length > 0 ? current.restaurant : null,
          items: nextItems,
        };
      }
      const nextItems = current.items.map((entry) =>
        entry.menuItemId === menuItemId ? { ...entry, quantity } : entry
      );
      return { ...current, items: nextItems };
    });
  }, []);

  const getItemQuantity = useCallback(
    (menuItemId: string) =>
      cart.items.find((entry) => entry.menuItemId === menuItemId)?.quantity ?? 0,
    [cart.items]
  );

  const clearCart = useCallback(() => {
    setCart(EMPTY_CART);
    setDrawerOpen(false);
  }, []);

  const totalItems = useMemo(
    () => cart.items.reduce((sum, entry) => sum + entry.quantity, 0),
    [cart.items]
  );

  const subtotal = useMemo(
    () =>
      cart.items.reduce(
        (sum, entry) => sum + entry.price * entry.quantity,
        0
      ),
    [cart.items]
  );

  const value = useMemo<CartContextValue>(
    () => ({
      restaurant: cart.restaurant,
      items: cart.items,
      totalItems,
      subtotal,
      isDrawerOpen,
      setDrawerOpen,
      addItem,
      removeItem,
      updateQuantity,
      getItemQuantity,
      clearCart,
    }),
    [
      cart.restaurant,
      cart.items,
      totalItems,
      subtotal,
      isDrawerOpen,
      addItem,
      removeItem,
      updateQuantity,
      getItemQuantity,
      clearCart,
    ]
  );

  return (
    <CartContext.Provider value={value}>
      {children}
      <ConfirmationDialog
        open={Boolean(pendingReplacement)}
        title="Replace items in your cart?"
        description={
          pendingReplacement
            ? `Your cart currently contains items from ${cart.restaurant?.name ?? "another restaurant"}. Start a new cart with ${pendingReplacement.item.name} from ${pendingReplacement.restaurant.name}?`
            : ""
        }
        confirmLabel="Replace cart"
        cancelLabel="Keep current cart"
        variant="destructive"
        onConfirm={confirmReplaceCart}
        onCancel={cancelReplaceCart}
      />
    </CartContext.Provider>
  );
}

export function useCart(): CartContextValue {
  const context = useContext(CartContext);
  if (!context) {
    throw new Error("useCart must be used within a CartProvider");
  }
  return context;
}
