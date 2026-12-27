import { cn } from "@/lib/utils";

interface LoadingSkeletonProps {
  className?: string;
}

export function LoadingSkeleton({ className }: LoadingSkeletonProps) {
  return (
    <div
      className={cn("animate-pulse rounded-lg bg-secondary", className)}
      aria-hidden="true"
    />
  );
}

export function RestaurantCardSkeleton() {
  return (
    <div className="overflow-hidden rounded-xl border border-border bg-surface">
      <LoadingSkeleton className="aspect-[16/9] w-full rounded-none" />
      <div className="space-y-3 p-4">
        <LoadingSkeleton className="h-4 w-2/3" />
        <LoadingSkeleton className="h-3.5 w-1/2" />
        <div className="flex items-center justify-between pt-2">
          <LoadingSkeleton className="h-5 w-16 rounded-full" />
          <LoadingSkeleton className="h-8 w-24" />
        </div>
      </div>
    </div>
  );
}

export function OrderCardSkeleton() {
  return (
    <div className="space-y-3 rounded-xl border border-border bg-surface p-4">
      <div className="flex items-center justify-between">
        <LoadingSkeleton className="h-4 w-24" />
        <LoadingSkeleton className="h-5 w-16 rounded-full" />
      </div>
      <LoadingSkeleton className="h-3.5 w-3/4" />
      <LoadingSkeleton className="h-3.5 w-1/2" />
      <div className="flex items-center justify-between pt-2">
        <LoadingSkeleton className="h-4 w-16" />
        <LoadingSkeleton className="h-8 w-24" />
      </div>
    </div>
  );
}
