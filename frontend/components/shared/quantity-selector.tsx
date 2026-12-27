"use client";

import { Minus, Plus } from "lucide-react";
import { cn } from "@/lib/utils";

interface QuantitySelectorProps {
  value: number;
  onIncrement: () => void;
  onDecrement: () => void;
  disabled?: boolean;
  size?: "sm" | "md";
  itemName?: string;
  className?: string;
}

export function QuantitySelector({
  value,
  onIncrement,
  onDecrement,
  disabled = false,
  size = "md",
  itemName = "item",
  className,
}: QuantitySelectorProps) {
  const heightClass = size === "sm" ? "h-8" : "h-9";
  const btnWidthClass = size === "sm" ? "w-7" : "w-8";

  return (
    <div
      className={cn(
        "inline-flex items-center rounded-lg border border-primary/40 bg-primary-soft text-primary",
        heightClass,
        disabled && "opacity-50 pointer-events-none",
        className
      )}
    >
      <button
        type="button"
        onClick={onDecrement}
        disabled={disabled}
        aria-label={`Decrease quantity of ${itemName}`}
        className={cn(
          "inline-flex h-full items-center justify-center rounded-l-lg transition-colors hover:bg-primary/10 cursor-pointer",
          btnWidthClass
        )}
      >
        <Minus className="h-3.5 w-3.5" />
      </button>
      <span
        className="min-w-[1.75rem] text-center text-xs font-semibold tabular-nums"
        aria-live="polite"
      >
        {value}
      </span>
      <button
        type="button"
        onClick={onIncrement}
        disabled={disabled}
        aria-label={`Increase quantity of ${itemName}`}
        className={cn(
          "inline-flex h-full items-center justify-center rounded-r-lg transition-colors hover:bg-primary/10 cursor-pointer",
          btnWidthClass
        )}
      >
        <Plus className="h-3.5 w-3.5" />
      </button>
    </div>
  );
}
