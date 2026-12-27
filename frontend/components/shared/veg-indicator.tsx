import { cn } from "@/lib/utils";

interface VegIndicatorProps {
  vegetarian: boolean;
  showLabel?: boolean;
  className?: string;
}

export function VegIndicator({
  vegetarian,
  showLabel = false,
  className,
}: VegIndicatorProps) {
  return (
    <span
      className={cn("inline-flex items-center gap-1.5", className)}
      title={vegetarian ? "Vegetarian" : "Non-vegetarian"}
    >
      <span
        className={cn(
          "inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-[4px] border-[1.5px]",
          vegetarian
            ? "border-emerald-600 dark:border-emerald-500"
            : "border-red-600 dark:border-red-500"
        )}
        aria-hidden="true"
      >
        <span
          className={cn(
            "h-2 w-2 rounded-full",
            vegetarian
              ? "bg-emerald-600 dark:bg-emerald-500"
              : "bg-red-600 dark:bg-red-500"
          )}
        />
      </span>
      {showLabel ? (
        <span className="text-xs font-medium text-muted-foreground">
          {vegetarian ? "Veg" : "Non-veg"}
        </span>
      ) : (
        <span className="sr-only">
          {vegetarian ? "Vegetarian" : "Non-vegetarian"}
        </span>
      )}
    </span>
  );
}
