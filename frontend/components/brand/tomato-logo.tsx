import { cn } from "@/lib/utils";

interface TomatoLogoProps {
  className?: string;
  size?: "sm" | "md" | "lg";
  inverted?: boolean;
}

const iconSizeMap = {
  sm: "h-7 w-7",
  md: "h-8 w-8",
  lg: "h-9 w-9",
};

const textSizeMap = {
  sm: "text-base",
  md: "text-lg",
  lg: "text-xl",
};

export function TomatoLogo({
  className,
  size = "md",
  inverted = false,
}: TomatoLogoProps) {
  return (
    <div className={cn("inline-flex items-center gap-2.5 select-none", className)}>
      <span
        className={cn(
          "inline-flex items-center justify-center rounded-lg shrink-0",
          iconSizeMap[size],
          inverted ? "bg-white/15 ring-1 ring-white/25" : "bg-primary shadow-button"
        )}
        aria-hidden="true"
      >
        <svg
          viewBox="0 0 28 28"
          fill="none"
          xmlns="http://www.w3.org/2000/svg"
          className="h-5 w-5"
        >
          {/* Minimal tomato silhouette with subtle calyx leaves */}
          <path
            d="M14 9.5C9.30558 9.5 5.5 12.6564 5.5 17C5.5 21.1421 9.05 24 14 24C18.95 24 22.5 21.1421 22.5 17C22.5 12.6564 18.6944 9.5 14 9.5Z"
            fill="#FFFFFF"
          />
          {/* Subtle leaf crown */}
          <path
            d="M14 9.2C14 7.4 15.1 5.9 16.5 5.2"
            stroke="#FFFFFF"
            strokeWidth="1.9"
            strokeLinecap="round"
          />
          <path
            d="M10.2 8.2C11.4 9.3 12.7 9.8 14 9.8C15.3 9.8 16.6 9.3 17.8 8.2"
            stroke="#FFFFFF"
            strokeWidth="1.9"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
          {/* Minimal live dot highlight */}
          <circle
            cx="10.2"
            cy="15.2"
            r="1.45"
            fill={inverted ? "#FFFFFF" : "#E53935"}
            fillOpacity={inverted ? "0.45" : "0.28"}
          />
        </svg>
      </span>
      <span
        className={cn(
          "font-semibold tracking-tight leading-none",
          textSizeMap[size],
          inverted ? "text-white" : "text-foreground"
        )}
      >
        Tomato{" "}
        <span className={inverted ? "text-white/80 font-medium" : "text-primary"}>
          Live
        </span>
      </span>
    </div>
  );
}
