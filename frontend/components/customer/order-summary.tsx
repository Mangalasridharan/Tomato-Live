import { VegIndicator } from "@/components/shared/veg-indicator";
import { formatINR } from "@/lib/format";

export interface OrderSummaryLine {
  id: string;
  name: string;
  quantity: number;
  unitPrice: number;
  vegetarian?: boolean;
}

interface OrderSummaryProps {
  restaurantName: string;
  restaurantAddress?: string;
  lines: OrderSummaryLine[];
  total: number;
  totalLabel?: string;
  note?: string;
}

export function OrderSummary({
  restaurantName,
  restaurantAddress,
  lines,
  total,
  totalLabel = "Total amount",
  note,
}: OrderSummaryProps) {
  return (
    <div className="rounded-xl border border-border bg-surface p-5 space-y-4">
      <div className="border-b border-border pb-3.5">
        <p className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
          Restaurant
        </p>
        <h3 className="mt-0.5 text-sm font-semibold text-foreground">
          {restaurantName}
        </h3>
        {restaurantAddress && (
          <p className="mt-0.5 text-xs text-muted-foreground">
            {restaurantAddress}
          </p>
        )}
      </div>

      <ul className="divide-y divide-border/80">
        {lines.map((line) => (
          <li
            key={line.id}
            className="flex items-start justify-between gap-3 py-2.5 text-sm"
          >
            <div className="flex items-start gap-2 min-w-0">
              {typeof line.vegetarian === "boolean" && (
                <VegIndicator
                  vegetarian={line.vegetarian}
                  className="mt-0.5"
                />
              )}
              <div className="min-w-0">
                <p className="font-medium text-foreground truncate">
                  {line.name}
                </p>
                <p className="text-xs text-muted-foreground tabular-nums">
                  {line.quantity} × {formatINR(line.unitPrice)}
                </p>
              </div>
            </div>
            <span className="shrink-0 font-medium text-foreground tabular-nums">
              {formatINR(line.unitPrice * line.quantity)}
            </span>
          </li>
        ))}
      </ul>

      <div className="border-t border-border pt-3.5 space-y-1.5">
        <div className="flex items-center justify-between text-sm font-semibold text-foreground">
          <span>{totalLabel}</span>
          <span className="tabular-nums">{formatINR(total)}</span>
        </div>
        {note && (
          <p className="text-[11px] leading-relaxed text-muted-foreground">
            {note}
          </p>
        )}
      </div>
    </div>
  );
}
