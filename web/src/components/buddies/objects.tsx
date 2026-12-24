/** The things the phone and the Mac send each other. */
import type { ReactNode } from "react"

const INK = "#1c0f3f"

function Thing({
  w,
  h,
  children,
}: {
  w: number
  h: number
  children: ReactNode
}) {
  return (
    <svg
      viewBox={`0 0 ${w} ${h}`}
      width={w}
      height={h}
      fill="none"
      aria-hidden="true"
      className="block"
    >
      {children}
    </svg>
  )
}

export function MessageThing() {
  return (
    <Thing w={104} h={88}>
      <path
        d="M22 0h60a22 22 0 0 1 22 22v24a22 22 0 0 1-22 22H46L24 88V68h-2A22 22 0 0 1 0 46V22A22 22 0 0 1 22 0z"
        fill="#fff"
      />
      <path
        d="M24 25h56M24 43h34"
        stroke="#5b2ce6"
        strokeWidth="8"
        strokeLinecap="round"
      />
    </Thing>
  )
}

export function CodeThing() {
  return (
    <Thing w={128} h={60}>
      <rect width="128" height="60" rx="18" fill={INK} />
      {[0, 1, 2, 3].map((i) => (
        <circle key={i} cx={28 + i * 24} cy="30" r="8" fill="#ffcb3d" />
      ))}
    </Thing>
  )
}

export function CallThing() {
  return (
    <Thing w={88} h={88}>
      <circle cx="44" cy="44" r="44" fill="#ff7a66" />
      <path
        d="M31 25c3-3 7-2 9 1l5 8c1 2 1 5-1 7l-4 4c3 6 7 10 13 13l4-4c2-2 5-2 7-1l8 5c3 2 4 6 1 9-4 5-10 6-17 3C44 65 27 48 25 37c-1-5 2-9 6-12z"
        fill="#fff"
      />
    </Thing>
  )
}

export function PhotoThing() {
  return (
    <Thing w={96} h={108}>
      <rect width="96" height="108" rx="12" fill="#fff" />
      <rect x="10" y="10" width="76" height="70" rx="6" fill="#8fd3ff" />
      <circle cx="66" cy="30" r="9" fill="#ffcb3d" />
      <path
        d="M10 68l22-24 18 18 12-10 24 20v2a6 6 0 0 1-6 6H16a6 6 0 0 1-6-6z"
        fill="#2aa877"
      />
      <path
        d="M22 94h34"
        stroke={INK}
        strokeWidth="6"
        strokeLinecap="round"
        opacity="0.3"
      />
    </Thing>
  )
}

export function FileThing() {
  return (
    <Thing w={84} h={104}>
      <path
        d="M12 0h44l28 28v64a12 12 0 0 1-12 12H12A12 12 0 0 1 0 92V12A12 12 0 0 1 12 0z"
        fill="#ffd9cf"
      />
      <path d="M56 0l28 28H64a8 8 0 0 1-8-8z" fill="#ff7a66" />
      <path
        d="M33 48v30l25-15z"
        fill="#ff7a66"
        stroke="#ff7a66"
        strokeWidth="6"
        strokeLinejoin="round"
      />
    </Thing>
  )
}

export function PasteThing() {
  return (
    <Thing w={112} h={72}>
      <rect y="6" width="112" height="66" rx="18" fill="#9c84ea" />
      <rect width="112" height="64" rx="18" fill="#fff" />
      <path
        d="M38 26h14v14H38zM38 26h-5a5 5 0 1 1 5-5zM52 26v-5a5 5 0 1 1 5 5zM52 40h5a5 5 0 1 1-5 5zM38 40v5a5 5 0 1 1-5-5z"
        stroke={INK}
        strokeWidth="4"
        strokeLinejoin="round"
        transform="translate(-6 -1)"
      />
      <path
        d="M68 22l9 21 9-21"
        stroke={INK}
        strokeWidth="5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </Thing>
  )
}
