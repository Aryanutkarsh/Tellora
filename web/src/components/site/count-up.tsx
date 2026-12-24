import { useEffect, useRef } from "react"
import { gsap } from "gsap"
import { useReducedMotion } from "@/hooks/use-media-query"
import { useInView } from "@/hooks/use-in-view"

/** Counts up to a number once, when it scrolls into view. */
export function CountUp({
  value,
  decimals = 0,
  duration = 1.6,
}: {
  value: number
  decimals?: number
  duration?: number
}) {
  const [ref, seen] = useInView<HTMLSpanElement>(0.6, true)
  const digits = useRef<HTMLSpanElement>(null)
  const reduced = useReducedMotion()

  useEffect(() => {
    if (!seen || reduced) return
    const state = { n: 0 }
    const tween = gsap.to(state, {
      n: value,
      duration,
      ease: "power3.out",
      onUpdate: () => {
        if (digits.current)
          digits.current.textContent = state.n.toFixed(decimals)
      },
    })
    return () => {
      tween.kill()
    }
  }, [seen, reduced, value, decimals, duration])

  return (
    <span ref={ref}>
      <span className="sr-only">{value.toFixed(decimals)}</span>
      <span ref={digits} aria-hidden="true">
        {value.toFixed(decimals)}
      </span>
    </span>
  )
}
