import { cn } from "@/lib/utils";
import type { OrderStatus } from "@/types/ordering";

const STATUS_STYLES: Record<
  OrderStatus,
  { label: string; className: string; dotClassName: string }
> = {
  PLACED: {
    label: "Placed",
    className:
      "border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/12 dark:text-amber-300",
    dotClassName: "bg-amber-500",
  },
  ACCEPTED: {
    label: "Accepted",
    className:
      "border-sky-200 bg-sky-50 text-sky-800 dark:border-sky-500/30 dark:bg-sky-500/12 dark:text-sky-300",
    dotClassName: "bg-sky-500",
  },
  READY: {
    label: "Ready",
    className:
      "border-violet-200 bg-violet-50 text-violet-800 dark:border-violet-500/30 dark:bg-violet-500/12 dark:text-violet-300",
    dotClassName: "bg-violet-500",
  },
  PICKED_UP: {
    label: "Picked up",
    className:
      "border-orange-200 bg-orange-50 text-orange-800 dark:border-orange-500/30 dark:bg-orange-500/12 dark:text-orange-300",
    dotClassName: "bg-orange-500",
  },
  DELIVERED: {
    label: "Delivered",
    className:
      "border-success-border bg-success-soft text-success-text",
    dotClassName: "bg-success",
  },
  CANCELLED: {
    label: "Cancelled",
    className:
      "border-primary-soft-border bg-primary-soft text-destructive-text",
    dotClassName: "bg-destructive",
  },
};

export function OrderStatusBadge({
  status,
  className,
}: {
  status: OrderStatus;
  className?: string;
}) {
  const style = STATUS_STYLES[status];
  return (
    <span
      className={cn(
        "inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-xs font-medium whitespace-nowrap",
        style.className,
        className
      )}
    >
      <span
        className={cn("h-1.5 w-1.5 rounded-full", style.dotClassName)}
        aria-hidden="true"
      />
      {style.label}
    </span>
  );
}
