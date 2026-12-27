import Link from "next/link";
import { ArrowRight, MapPin } from "lucide-react";
import { FoodImage } from "@/components/shared/food-image";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import type { Restaurant } from "@/types/ordering";

interface RestaurantCardProps {
  restaurant: Restaurant;
}

export function RestaurantCard({ restaurant }: RestaurantCardProps) {
  return (
    <article className="group flex flex-col overflow-hidden rounded-xl border border-border bg-surface transition-all duration-150 hover:border-slate-300 dark:hover:border-neutral-700 hover:shadow-card">
      <Link
        href={`/customer/restaurants/${restaurant.id}`}
        className="relative aspect-[16/9] w-full overflow-hidden bg-secondary"
      >
        <FoodImage
          src=""
          alt={`${restaurant.name}`}
          fallbackLabel={restaurant.name}
        />
        <div className="absolute left-3 top-3">
          <Badge
            variant={restaurant.active ? "success" : "secondary"}
            className="bg-surface/95 backdrop-blur-sm"
          >
            <span
              className={`h-1.5 w-1.5 rounded-full ${
                restaurant.active ? "bg-success" : "bg-muted-foreground"
              }`}
              aria-hidden="true"
            />
            {restaurant.active ? "Open" : "Unavailable"}
          </Badge>
        </div>
      </Link>

      <div className="flex flex-1 flex-col p-4">
        <div className="space-y-1.5">
          <Link
            href={`/customer/restaurants/${restaurant.id}`}
            className="block text-base font-semibold tracking-tight text-foreground transition-colors group-hover:text-primary"
          >
            {restaurant.name}
          </Link>
          <p className="flex items-start gap-1.5 text-xs text-muted-foreground">
            <MapPin className="mt-0.5 h-3.5 w-3.5 shrink-0 text-primary/80" />
            <span className="line-clamp-2">{restaurant.address}</span>
          </p>
        </div>

        <div className="mt-4 flex items-center justify-between border-t border-border/80 pt-3">
          <span className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
            {restaurant.active ? "Accepting orders" : "Currently closed"}
          </span>
          <Button asChild size="sm" variant="outline">
            <Link href={`/customer/restaurants/${restaurant.id}`}>
              View Menu
              <ArrowRight className="h-3.5 w-3.5" />
            </Link>
          </Button>
        </div>
      </div>
    </article>
  );
}
