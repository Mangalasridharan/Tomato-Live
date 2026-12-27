"use client";

import { useState } from "react";
import { UtensilsCrossed } from "lucide-react";
import { cn } from "@/lib/utils";

interface FoodImageProps {
  src: string;
  alt: string;
  className?: string;
  fallbackLabel?: string;
}

export function FoodImage({
  src,
  alt,
  className,
  fallbackLabel,
}: FoodImageProps) {
  const [hasError, setHasError] = useState(false);

  if (!src || hasError) {
    return (
      <div
        className={cn(
          "flex flex-col items-center justify-center gap-1.5 bg-secondary text-muted-foreground",
          className
        )}
        role="img"
        aria-label={alt}
      >
        <UtensilsCrossed className="h-5 w-5 opacity-60" />
        {fallbackLabel && (
          <span className="px-2 text-center text-[11px] font-medium line-clamp-1">
            {fallbackLabel}
          </span>
        )}
      </div>
    );
  }

  return (
    // eslint-disable-next-line @next/next/no-img-element
    <img
      src={src}
      alt={alt}
      loading="lazy"
      onError={() => setHasError(true)}
      className={cn("h-full w-full object-cover", className)}
    />
  );
}
