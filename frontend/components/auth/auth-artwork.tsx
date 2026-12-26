import { TomatoLogo } from "@/components/brand/tomato-logo";

export function AuthArtwork() {
  return (
    <aside
      className="relative hidden lg:flex lg:w-[55%] flex-col justify-between overflow-hidden bg-[#D63632] p-12 xl:p-16 text-white"
      aria-label="Tomato Live platform overview"
    >
      {/* Subtle warm radial glow for depth without flashy gradients */}
      <div
        className="pointer-events-none absolute inset-0"
        style={{
          background:
            "radial-gradient(circle at 75% 22%, rgba(255, 255, 255, 0.10), transparent 48%), radial-gradient(circle at 18% 88%, rgba(127, 29, 29, 0.28), transparent 55%)",
        }}
        aria-hidden="true"
      />

      {/* Subtle map-inspired street grid pattern */}
      <svg
        className="pointer-events-none absolute inset-0 h-full w-full opacity-[0.14]"
        xmlns="http://www.w3.org/2000/svg"
        aria-hidden="true"
      >
        <defs>
          <pattern
            id="city-grid"
            width="64"
            height="64"
            patternUnits="userSpaceOnUse"
          >
            <path
              d="M 64 0 L 0 0 0 64"
              fill="none"
              stroke="white"
              strokeWidth="0.9"
            />
            <path
              d="M 0 32 H 64 M 32 0 V 64"
              fill="none"
              stroke="white"
              strokeWidth="0.4"
              strokeDasharray="3 5"
            />
          </pattern>
        </defs>
        <rect width="100%" height="100%" fill="url(#city-grid)" />
      </svg>

      {/* Subtle curved arterial road lines */}
      <svg
        className="pointer-events-none absolute inset-0 h-full w-full opacity-[0.12]"
        viewBox="0 0 800 900"
        fill="none"
        preserveAspectRatio="xMidYMid slice"
        xmlns="http://www.w3.org/2000/svg"
        aria-hidden="true"
      >
        <path
          d="M -60 180 C 140 160, 220 340, 420 300 C 600 264, 680 120, 860 160"
          stroke="white"
          strokeWidth="1.5"
        />
        <path
          d="M -40 620 C 160 590, 260 440, 480 480 C 660 512, 720 680, 860 660"
          stroke="white"
          strokeWidth="1.5"
        />
        <circle cx="420" cy="300" r="5" fill="white" fillOpacity="0.6" />
        <circle cx="480" cy="480" r="5" fill="white" fillOpacity="0.6" />
      </svg>

      {/* Top wordmark accent (subtle) */}
      <div className="relative z-10 flex items-center justify-between">
        <TomatoLogo size="sm" inverted className="opacity-95" />
        <span className="inline-flex items-center gap-2 rounded-full border border-white/25 bg-white/10 px-3 py-1 text-xs font-medium tracking-wide text-white/95">
          <span className="h-1.5 w-1.5 rounded-full bg-white" />
          Live dispatch network
        </span>
      </div>

      {/* Center illustration: restaurant -> connected delivery route -> rider -> doorstep */}
      <div className="relative z-10 my-auto flex flex-col items-center justify-center py-6">
        <div className="w-full max-w-[520px]">
          <svg
            viewBox="0 0 560 320"
            fill="none"
            xmlns="http://www.w3.org/2000/svg"
            className="w-full h-auto"
            role="img"
            aria-label="Illustration of a delivery rider carrying an order from a restaurant along a connected route to a doorstep"
          >
            {/* Soft map island backdrop */}
            <rect
              x="20"
              y="20"
              width="520"
              height="280"
              rx="20"
              fill="#FFFFFF"
              fillOpacity="0.08"
              stroke="#FFFFFF"
              strokeOpacity="0.22"
              strokeWidth="1"
            />

            {/* Abstract map blocks */}
            <rect x="44" y="46" width="68" height="44" rx="8" fill="#FFFFFF" fillOpacity="0.06" />
            <rect x="128" y="46" width="96" height="32" rx="8" fill="#FFFFFF" fillOpacity="0.05" />
            <rect x="364" y="46" width="84" height="40" rx="8" fill="#FFFFFF" fillOpacity="0.06" />
            <rect x="462" y="46" width="54" height="58" rx="8" fill="#FFFFFF" fillOpacity="0.05" />
            <rect x="44" y="218" width="96" height="56" rx="8" fill="#FFFFFF" fillOpacity="0.06" />
            <rect x="206" y="232" width="128" height="42" rx="8" fill="#FFFFFF" fillOpacity="0.05" />
            <rect x="404" y="220" width="112" height="54" rx="8" fill="#FFFFFF" fillOpacity="0.06" />

            {/* Subtle secondary streets */}
            <path d="M 20 132 H 540" stroke="#FFFFFF" strokeOpacity="0.1" strokeWidth="1" />
            <path d="M 20 202 H 540" stroke="#FFFFFF" strokeOpacity="0.1" strokeWidth="1" />
            <path d="M 176 20 V 300" stroke="#FFFFFF" strokeOpacity="0.1" strokeWidth="1" />
            <path d="M 384 20 V 300" stroke="#FFFFFF" strokeOpacity="0.1" strokeWidth="1" />

            {/* Connected delivery route path */}
            <path
              d="M 118 168 C 166 168, 178 112, 232 112 C 284 112, 286 164, 344 164 C 384 164, 404 142, 442 142"
              stroke="#FFFFFF"
              strokeWidth="3"
              strokeLinecap="round"
              strokeDasharray="7 8"
              strokeOpacity="0.88"
            />
            {/* Active completed route segment */}
            <path
              d="M 118 168 C 166 168, 178 112, 232 112 C 262 112, 276 132, 294 146"
              stroke="#FFFFFF"
              strokeWidth="3.5"
              strokeLinecap="round"
            />

            {/* Route waypoint pulses */}
            <circle cx="118" cy="168" r="14" fill="#FFFFFF" fillOpacity="0.16" />
            <circle cx="118" cy="168" r="6" fill="#FFFFFF" />

            <circle cx="442" cy="142" r="14" fill="#FFFFFF" fillOpacity="0.16" />
            <circle cx="442" cy="142" r="6" fill="#FFFFFF" />

            {/* Restaurant / Kitchen Node (left) */}
            <g transform="translate(68, 92)">
              <rect
                x="0"
                y="0"
                width="98"
                height="62"
                rx="12"
                fill="#FFFFFF"
              />
              {/* Storefront icon */}
              <path
                d="M 30 25 H 68 L 65 18 H 33 L 30 25 Z"
                fill="#E53935"
              />
              <rect x="33" y="25" width="32" height="20" rx="2" fill="#FEE2E2" />
              <rect x="44" y="33" width="10" height="12" rx="1.5" fill="#E53935" />
              <line x1="33" y1="25" x2="65" y2="25" stroke="#B71C1C" strokeWidth="1.5" />
              <text
                x="49"
                y="56"
                textAnchor="middle"
                fill="#111827"
                fontSize="8.5"
                fontWeight="600"
                letterSpacing="0.02em"
              >
                Kitchen
              </text>
            </g>

            {/* Delivery Rider Badge (center-moving along route) */}
            <g transform="translate(230, 88)">
              <circle cx="52" cy="48" r="38" fill="#FFFFFF" fillOpacity="0.14" />
              <rect
                x="14"
                y="12"
                width="76"
                height="72"
                rx="18"
                fill="#FFFFFF"
                stroke="#FECACA"
                strokeWidth="2"
              />
              {/* Delivery scooter + rider silhouette */}
              {/* Delivery box */}
              <rect x="28" y="34" width="16" height="14" rx="2.5" fill="#E53935" />
              <circle cx="36" cy="41" r="2.4" fill="#FFFFFF" />
              {/* Scooter deck & rear wheel */}
              <path
                d="M 32 54 H 58 L 66 40 H 71"
                stroke="#111827"
                strokeWidth="2.8"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
              <path
                d="M 46 54 L 51 44 H 60"
                stroke="#111827"
                strokeWidth="2.6"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
              {/* Rider head & torso */}
              <circle cx="52" cy="30" r="5" fill="#111827" />
              <path
                d="M 48 36 L 54 44 L 62 42"
                stroke="#111827"
                strokeWidth="3"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
              {/* Wheels */}
              <circle cx="35" cy="58" r="6" fill="#111827" />
              <circle cx="35" cy="58" r="2.3" fill="#FFFFFF" />
              <circle cx="67" cy="58" r="6" fill="#111827" />
              <circle cx="67" cy="58" r="2.3" fill="#FFFFFF" />
              {/* Small live badge */}
              <rect x="28" y="70" width="48" height="10" rx="5" fill="#FEF2F2" />
              <circle cx="36" cy="75" r="2" fill="#E53935" />
              <text
                x="54"
                y="78"
                textAnchor="middle"
                fill="#B71C1C"
                fontSize="6.5"
                fontWeight="700"
                letterSpacing="0.04em"
              >
                ON ROUTE
              </text>
            </g>

            {/* Doorstep Destination Node (right) */}
            <g transform="translate(394, 68)">
              <rect
                x="0"
                y="0"
                width="98"
                height="62"
                rx="12"
                fill="#FFFFFF"
              />
              {/* House / Doorstep icon */}
              <path
                d="M 32 30 L 49 16 L 66 30"
                stroke="#E53935"
                strokeWidth="2.6"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
              <path
                d="M 36 28 V 44 H 62 V 28"
                fill="#FEE2E2"
              />
              <rect x="45" y="34" width="8" height="10" rx="1.5" fill="#E53935" />
              <text
                x="49"
                y="56"
                textAnchor="middle"
                fill="#111827"
                fontSize="8.5"
                fontWeight="600"
                letterSpacing="0.02em"
              >
                Doorstep
              </text>
            </g>

            {/* Subtle ETA indicator chip */}
            <g transform="translate(222, 192)">
              <rect
                x="0"
                y="0"
                width="120"
                height="28"
                rx="14"
                fill="#FFFFFF"
                fillOpacity="0.16"
                stroke="#FFFFFF"
                strokeOpacity="0.3"
                strokeWidth="1"
              />
              <circle cx="15" cy="14" r="3.5" fill="#FFFFFF" />
              <text
                x="26"
                y="17.5"
                fill="#FFFFFF"
                fontSize="10"
                fontWeight="600"
                letterSpacing="0.01em"
              >
                Live route active
              </text>
            </g>
          </svg>
        </div>
      </div>

      {/* Bottom copy */}
      <div className="relative z-10 max-w-md space-y-3">
        <h2 className="text-3xl xl:text-[2.25rem] font-semibold tracking-tight leading-[1.15] text-white">
          From kitchen to doorstep.
        </h2>
        <p className="text-[15px] leading-relaxed text-white/85">
          Intelligent dispatch. Seamless deliveries. Real-time tracking.
        </p>
      </div>
    </aside>
  );
}
