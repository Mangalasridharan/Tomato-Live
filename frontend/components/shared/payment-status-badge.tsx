import { cn } from "@/lib/utils";
import type { PaymentStatus } from "@/types/ordering";

const PAYMENT_STYLES: Record<
  PaymentStatus,
  { label: string; className: string }
> = {
  PENDING: {
    label: "Payment Pending",
    className:
      "border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/12 dark:text-amber-300",
  },
  PAID: {
    label: "Paid",
    className: "border-success-border bg-success-soft text-success-text",
  },
  FAILED: {
    label: "Payment Failed",
    className:
      "border-primary-soft-border bg-primary-soft text-destructive-text",
  },
  REFUNDED: {
    label: "Refunded",
    className: "border-border bg-secondary text-secondary-foreground",
  },
};

export function PaymentStatusBadge({
  status,
  compact = false,
  className,
}: {
  status: PaymentStatus;
  compact?: boolean;
  className?: string;
}) {
  const style = PAYMENT_STYLES[status];
  const label = compact ? status.charAt(0) + status.slice(1).toLowerCase() : style.label;
  return (
    <span
      className={cn(
        "inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-medium whitespace-nowrap",
        style.className,
        className
      )}
    >
      {label}
    </span>
  );
}
