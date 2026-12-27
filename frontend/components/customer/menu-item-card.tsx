"use client";

import { Plus } from "lucide-react";
import { FoodImage } from "@/components/shared/food-image";
import { QuantitySelector } from "@/components/shared/quantity-selector";
import { VegIndicator } from "@/components/shared/veg-indicator";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { formatINR } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { MenuItem } from "@/types/ordering";

interface MenuItemCardProps {
  item: MenuItem;
  quantity: number;
  onAdd: () => void;
  onIncrement: () => void;
  onDecrement: () => void;
}

export function MenuItemCard({
  item,
  quantity,
  onAdd,
  onIncrement,
  onDecrement,
}: MenuItemCardProps) {
  return (
    <article
      className={cn(
        "flex gap-4 rounded-xl border border-border bg-surface p-4 transition-colors",
        item.available
          ? "hover:border-slate-300 dark:hover:border-neutral-700"
          : "opacity-75"
      )}
    >
      <div className="flex flex-1 flex-col justify-between gap-3 min-w-0">
        <div className="space-y-1.5">
          <div className="flex flex-wrap items-center gap-2">
            <VegIndicator vegetarian={item.vegetarian} />
            <h3 className="text-sm sm:text-[15px] font-semibold text-foreground">
              {item.name}
            </h3>
            {!item.available && (
              <Badge variant="secondary" className="text-[11px]">
                Unavailable
              </Badge>
            )}
          </div>
          <p className="text-xs sm:text-sm font-semibold text-foreground tabular-nums">
            {formatINR(item.price)}
          </p>
          <p className="text-xs leading-relaxed text-muted-foreground line-clamp-2">
            {item.description}
          </p>
        </div>

        <div className="flex items-center gap-2 pt-1">
          {quantity > 0 ? (
            <QuantitySelector
              itemName={item.name}
              value={quantity}
              onIncrement={onIncrement}
              onDecrement={onDecrement}
              disabled={!item.available}
            />
          ) : (
            <Button
              type="button"
              size="sm"
              variant={item.available ? "default" : "secondary"}
              disabled={!item.available}
              onClick={onAdd}
            >
              <Plus className="h-3.5 w-3.5" />
              {item.available ? "Add to Cart" : "Unavailable"}
            </Button>
          )}
        </div>
      </div>

      <div className="relative h-24 w-24 sm:h-28 sm:w-28 shrink-0 overflow-hidden rounded-lg border border-border bg-secondary">
        <FoodImage
          src={item.imageUrl}
          alt={item.name}
          fallbackLabel={item.name}
          className={!item.available ? "grayscale" : undefined}
        />
      </div>
    </article>
  );
}
