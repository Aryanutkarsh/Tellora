import type { CSSProperties } from "react"
import { useGaze } from "@/lib/gaze"
import { cn } from "@/lib/utils"

export type Mood = "awake" | "happy" | "asleep" | "alert"

const INK = "#1c0f3f"
const stroke = {
  fill: "none",
  stroke: INK,
  strokeWidth: 8,
  strokeLinecap: "round",
} as const

function Face({
  x,
  y,
  size,
  mood,
  delay = 0,
}: {
  x: number
  y: number
  size: number
  mood: Mood
  delay?: number
}) {
  return (
    <g transform={`translate(${x} ${y}) scale(${size})`}>
      <g className="face-look">
        {mood === "happy" && (
          <>
            <path d="M-42 4 q12 -18 24 0 M18 4 q12 -18 24 0" {...stroke} />
            <path d="M-14 20 q14 18 28 0z" fill={INK} />
          </>
        )}
        {mood === "asleep" && (
          <>
            <path d="M-42 -2 q12 12 24 0 M18 -2 q12 12 24 0" {...stroke} />
            <ellipse cy="26" rx="6" ry="5" fill={INK} />
          </>
        )}
        {(mood === "awake" || mood === "alert") && (
          <>
            <g className="blink" style={{ animationDelay: `${delay}s` }}>
              <rect
                x="-38"
                y="-20"
                width="17"
                height="36"
                rx="8.5"
                fill={INK}
              />
              <rect x="21" y="-20" width="17" height="36" rx="8.5" fill={INK} />
            </g>
            {mood === "alert" ? (
              <ellipse cy="32" rx="9" ry="11" fill={INK} />
            ) : (
              <path d="M-11 27 q11 11 22 0" {...stroke} strokeWidth={7} />
            )}
          </>
        )}
      </g>
    </g>
  )
}

function Snore({ x, y }: { x: number; y: number }) {
  return (
    <g transform={`translate(${x} ${y})`} fill="currentColor">
      {[0, 1.1, 2.2].map((delay) => (
        <path
          key={delay}
          d="M0 0h20v6L9 20h11v6H-1v-6L10 6H0z"
          style={{
            animation: "snore 3.3s ease-out infinite both",
            animationDelay: `${delay}s`,
          }}
        />
      ))}
    </g>
  )
}

type BuddyProps = {
  mood?: Mood
  className?: string
  style?: CSSProperties
}

/** The Android phone. Always mint. */
export function PhoneBuddy({ mood = "awake", className, style }: BuddyProps) {
  const ref = useGaze<SVGSVGElement>()
  return (
    <svg
      ref={ref}
      viewBox="0 0 200 372"
      aria-hidden="true"
      className={cn("overflow-visible", className)}
      style={style}
    >
      <rect x="196" y="96" width="8" height="52" rx="4" fill="#0f0726" />
      <rect width="200" height="372" rx="44" fill={INK} />
      <rect
        x="1.5"
        y="1.5"
        width="197"
        height="369"
        rx="42.5"
        fill="none"
        stroke="#fff"
        strokeOpacity="0.28"
        strokeWidth="3"
      />
      <rect x="12" y="12" width="176" height="348" rx="33" fill="#4fe0a5" />
      <path
        d="M121 12h34a33 33 0 0 1 33 33v52L46 360h-1A33 33 0 0 1 12 327V214z"
        fill="#fff"
        fillOpacity="0.2"
      />
      <circle cx="100" cy="32" r="7" fill={INK} />
      <Face x={100} y={142} size={1.18} mood={mood} />
      <rect
        x="70"
        y="342"
        width="60"
        height="6"
        rx="3"
        fill={INK}
        opacity="0.5"
      />
      {mood === "asleep" && <Snore x={168} y={-14} />}
    </svg>
  )
}

/** The MacBook. Always yellow. */
export function MacBuddy({ mood = "awake", className, style }: BuddyProps) {
  const ref = useGaze<SVGSVGElement>()
  return (
    <svg
      ref={ref}
      viewBox="0 0 560 350"
      aria-hidden="true"
      className={cn("overflow-visible", className)}
      style={style}
    >
      <rect x="46" width="468" height="322" rx="28" fill={INK} />
      <rect
        x="47.5"
        y="1.5"
        width="465"
        height="319"
        rx="26.5"
        fill="none"
        stroke="#fff"
        strokeOpacity="0.28"
        strokeWidth="3"
      />
      <rect x="59" y="13" width="442" height="292" rx="17" fill="#ffcb3d" />
      <path d="M334 13h118L240 305H122z" fill="#fff" fillOpacity="0.24" />
      <path
        d="M238 12h84v7a10 10 0 0 1-10 10h-64a10 10 0 0 1-10-10z"
        fill={INK}
      />
      <Face x={280} y={158} size={1.75} mood={mood} delay={-1.7} />
      <path
        d="M0 318h560v8a24 24 0 0 1-24 24H24a24 24 0 0 1-24-24z"
        fill="#c9b8ff"
      />
      <path
        d="M0 338a24 24 0 0 0 24 12h512a24 24 0 0 0 24-12z"
        fill="#9c84ea"
      />
      <path
        d="M228 318h104a12 12 0 0 1-12 11h-80a12 12 0 0 1-12-11z"
        fill="#9c84ea"
      />
      {mood === "asleep" && <Snore x={500} y={-20} />}
    </svg>
  )
}

/** The cloud, which has nothing to do here. */
export function SleepyCloud({ className }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 320 220"
      aria-hidden="true"
      className={cn("overflow-visible", className)}
    >
      <g className="origin-bottom animate-breathe [transform-box:fill-box]">
        <path
          d="M78 206a62 62 0 0 1-8-123 84 84 0 0 1 157-24 66 66 0 0 1 20 147z"
          fill="#fff"
        />
        <path
          d="M78 206a62 62 0 0 1-60-46c40 24 226 28 292-10a66 66 0 0 1-63 56z"
          fill="#c9b8ff"
        />
        <Face x={160} y={112} size={1.15} mood="asleep" />
      </g>
      <Snore x={262} y={24} />
    </svg>
  )
}

/** A round portrait with a face, for the author's badge. */
export function FaceBadge({ className }: { className?: string }) {
  const ref = useGaze<SVGSVGElement>()
  return (
    <svg
      ref={ref}
      viewBox="0 0 160 160"
      aria-hidden="true"
      className={cn("overflow-visible", className)}
    >
      <circle cx="80" cy="80" r="80" fill={INK} />
      <circle cx="80" cy="80" r="69" fill="#ff7a66" />
      <path
        d="M102 14.600a69 69 0 0 1 39 34L64 147a69 69 0 0 1-39-25z"
        fill="#fff"
        fillOpacity="0.22"
      />
      <Face x={80} y={78} size={0.92} mood="awake" delay={-0.8} />
    </svg>
  )
}
