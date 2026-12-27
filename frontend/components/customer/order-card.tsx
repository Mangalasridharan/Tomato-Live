import Link from "next/link";
import { ArrowRight, Clock } from "lucide-react";
import { OrderStatusBadge } from "@/components/shared/order-status-badge";
import { PaymentStatusBadge } from "@/components/shared/payment-status-badge";
import { Button } from "@/components/ui/button";
import {
  formatDateTime,
  formatINR,
  formatOrderCode,
} from "@/lib/format";
import type { Order } from "@/types/ordering";

interface OrderCardProps {
  order: Order;
  restaurantName?: string;
}

export function OrderCard({ order, restaurantName }: OrderCardProps) {
  const itemSummary = order.items
    .map((item) => `${item.quantity} × ${item.itemName}`)
    .join(", ");

  return (
    <article className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-5 transition-colors hover:border-slate-300 dark:hover:border-neutral-700">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="text-base font-semibold text-foreground">
              {restaurantName ?? `Order ${formatOrderCode(order.id)}`}
            </h3>
            <span className="font-mono text-xs text-muted-foreground">
              {formatOrderCode(order.id)}
            </span>
          </div>
          <p className="flex items-center gap-1.5 text-xs text-muted-foreground">
            <Clock className="h-3.5 w-3.5 shrink-0" />
            {formatDateTime(order.createdAt)}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <OrderStatusBadge status={order.status} />
          <PaymentStatusBadge status={order.paymentStatus} compact />
        </div>
      </div>

      <p className="text-sm text-muted-foreground line-clamp-2">{itemSummary}</p>

      <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border/80 pt-3.5">
        <div className="space-y-0.5">
          <p className="text-[11px] uppercase tracking-wider text-muted-foreground">
            Server total
          </p>
          <p className="text-sm font-semibold text-foreground tabular-nums">
            {formatINR(order.total)}
          </p>
        </div>

        <Button asChild size="sm" variant="outline">
          <Link href={`/customer/orders/${order.id}`}>
            View Order Details
            <ArrowRight className="h-3.5 w-3.5" />
          </Link>
        </Button>
      </div>
    </article>
  );
}
