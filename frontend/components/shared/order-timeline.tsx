import { Check, XCircle } from "lucide-react";
import { formatDateTime } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { Order, OrderStatus } from "@/types/ordering";

const LIFECYCLE_STEPS: ReadonlyArray<{
  status: Exclude<OrderStatus, "CANCELLED">;
  label: string;
  description: string;
}> = [
  {
    status: "PLACED",
    label: "Placed",
    description: "Order received by Tomato Live",
  },
  {
    status: "ACCEPTED",
    label: "Accepted",
    description: "Restaurant confirmed and preparing",
  },
  {
    status: "READY",
    label: "Ready",
    description: "Order packed and ready for pickup",
  },
  {
    status: "PICKED_UP",
    label: "Picked up",
    description: "Rider collected your order",
  },
  {
    status: "DELIVERED",
    label: "Delivered",
    description: "Delivered to your doorstep",
  },
];

function getStepTimestamp(
  order: Order,
  status: Exclude<OrderStatus, "CANCELLED">
): string | null {
  if (status === "PLACED") return order.createdAt;
  if (status === order.status) return order.updatedAt;
  return null;
}

export function OrderTimeline({ order }: { order: Order }) {
  if (order.status === "CANCELLED") {
    return (
      <div className="rounded-xl border border-primary-soft-border bg-primary-soft p-4">
        <div className="flex items-start gap-3">
          <XCircle className="mt-0.5 h-5 w-5 shrink-0 text-destructive" />
          <div className="space-y-1">
            <p className="text-sm font-semibold text-foreground">
              Order cancelled
            </p>
            <p className="text-sm text-destructive-text">
              This order was cancelled and will not be fulfilled.
            </p>
            <p className="text-xs text-muted-foreground">
              Updated {formatDateTime(order.updatedAt)}
            </p>
          </div>
        </div>
      </div>
    );
  }

  const currentIndex = LIFECYCLE_STEPS.findIndex(
    (step) => step.status === order.status
  );

  return (
    <ol className="space-y-0" aria-label="Order lifecycle timeline">
      {LIFECYCLE_STEPS.map((step, index) => {
        const isCompleted = index < currentIndex || order.status === "DELIVERED";
        const isCurrent = index === currentIndex && order.status !== "DELIVERED";
        const isLast = index === LIFECYCLE_STEPS.length - 1;
        const timestamp =
          isCompleted || isCurrent ? getStepTimestamp(order, step.status) : null;

        return (
          <li key={step.status} className="relative flex gap-3.5 pb-6 last:pb-0">
            {!isLast && (
              <span
                className={cn(
                  "absolute left-[13px] top-7 h-[calc(100%-1.25rem)] w-[2px]",
                  index < currentIndex ? "bg-primary" : "bg-border"
                )}
                aria-hidden="true"
              />
            )}
            <span
              className={cn(
                "relative z-10 flex h-7 w-7 shrink-0 items-center justify-center rounded-full border text-xs font-semibold transition-colors",
                isCompleted
                  ? "border-primary bg-primary text-white"
                  : isCurrent
                    ? "border-primary bg-primary-soft text-primary ring-4 ring-primary/10"
                    : "border-border bg-surface text-muted-foreground"
              )}
            >
              {isCompleted ? <Check className="h-3.5 w-3.5" /> : index + 1}
            </span>
            <div className="flex-1 pt-0.5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p
                  className={cn(
                    "text-sm font-medium",
                    isCompleted || isCurrent
                      ? "text-foreground"
                      : "text-muted-foreground"
                  )}
                >
                  {step.label}
                </p>
                {timestamp && (
                  <span className="text-xs text-muted-foreground">
                    {formatDateTime(timestamp)}
                  </span>
                )}
              </div>
              <p className="mt-0.5 text-xs text-muted-foreground">
                {step.description}
              </p>
            </div>
          </li>
        );
      })}
    </ol>
  );
}
