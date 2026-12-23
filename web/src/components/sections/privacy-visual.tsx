import { useEffect, useRef } from "react"
import { LockKeyhole } from "lucide-react"
import { AppIcon } from "@/components/mockups/atoms"
import { useInView } from "@/hooks/use-in-view"
import { useReducedMotion } from "@/hooks/use-media-query"

const HEX = "0123456789abcdef"
const COLUMNS = 24
const ROWS = 7

const randomRow = () =>
  Array.from({ length: COLUMNS }, () => HEX[Math.floor(Math.random() * 16)])

/** Hex that keeps changing, standing in for encrypted traffic. */
function CipherStream({ playing }: { playing: boolean }) {
  const ref = useRef<HTMLPreElement>(null)

  useEffect(() => {
    const rows = Array.from({ length: ROWS }, randomRow)
    const draw = () => {
      if (!ref.current) return
      ref.current.textContent = rows
        .map((row) => row.join("").replace(/(..)(?!$)/g, "$1 "))
        .join("\n")
    }
    draw()
    if (!playing) return
    const timer = setInterval(() => {
      for (const row of rows) {
        // The stream flows from the phone to the Mac.
        row.pop()
        row.pop()
        row.unshift(
          HEX[Math.floor(Math.random() * 16)],
          HEX[Math.floor(Math.random() * 16)]
        )
      }
      draw()
    }, 160)
    return () => clearInterval(timer)
  }, [playing])

  return (
    <pre
      ref={ref}
      className="font-mono text-[13px] leading-[1.75] text-violet-soft/85"
    />
  )
}

function Message() {
  return (
    <div className="flex items-start gap-3 rounded-[18px] bg-[#2a2440] p-3.5">
      <AppIcon app="Messages" />
      <div>
        <p className="text-sm font-semibold">Priya</p>
        <p className="text-sm leading-snug text-foreground/80">
          Running late, 10 minutes!
        </p>
      </div>
    </div>
  )
}

export function PrivacyVisual() {
  const [ref, inView] = useInView<HTMLDivElement>()
  const reduced = useReducedMotion()

  return (
    <div
      ref={ref}
      role="img"
      aria-label="A message is readable on the phone and on the Mac. In between, it travels directly as AES-256-GCM encrypted data."
      className="grid grid-cols-[minmax(0,1fr)] items-center lg:grid-cols-[300px_1fr_minmax(0,380px)]"
    >
      <div className="mx-auto w-full max-w-[300px] rounded-[34px] border border-white/22 bg-ink-2 p-3 pt-9 pb-10 lg:mx-0">
        <Message />
        <p className="mt-6 text-center text-sm text-muted-foreground">
          On your phone
        </p>
      </div>
      <div className="relative flex flex-col items-center py-6 lg:py-0">
        <div className="absolute inset-y-0 left-1/2 w-px bg-violet/50 lg:inset-x-0 lg:top-1/2 lg:left-0 lg:h-px lg:w-full" />
        <div className="relative overflow-hidden bg-ink [mask-image:linear-gradient(90deg,transparent,#000_18%,#000_82%,transparent)] px-3 py-4">
          <CipherStream playing={inView && !reduced} />
        </div>
        <p className="relative mt-1 flex items-center gap-2 rounded-full border border-violet/40 bg-ink px-4 py-2 font-mono text-xs text-violet-soft">
          <LockKeyhole className="size-3.5" />
          AES-256-GCM
        </p>
      </div>
      <div className="mx-auto w-full max-w-[380px] px-4 lg:mr-0">
        <div className="rounded-t-[18px] border border-white/22 bg-ink-2 p-4 pt-9 pb-10">
          <Message />
          <p className="mt-6 text-center text-sm text-muted-foreground">
            On your Mac
          </p>
        </div>
        <div className="-mx-4 h-3 rounded-b-[12px] bg-[#3a3649]" />
      </div>
    </div>
  )
}
