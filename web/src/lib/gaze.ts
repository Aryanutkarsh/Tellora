import { useEffect, useRef } from "react"

/**
 * Makes the characters look at things. Each watched element gets --look-x and
 * --look-y (from -1 to 1), and `.face-look` turns those into movement.
 */
type Looker = { el: HTMLElement | SVGElement; x: number; y: number }

const lookers = new Set<Looker>()
let target = { x: 0, y: 0 }
let frame = 0
let pointerAt = -Infinity

function step() {
  // Read every position before writing any style.
  const boxes = [...lookers].map(
    (l) => [l, l.el.getBoundingClientRect()] as const
  )
  let moving = false
  for (const [looker, box] of boxes) {
    const dx = target.x - (box.left + box.width / 2)
    const dy = target.y - (box.top + box.height / 2)
    const distance = Math.hypot(dx, dy) || 1
    const reach = Math.min(1, distance / 260) / distance
    const x = looker.x + (dx * reach - looker.x) * 0.14
    const y = looker.y + (dy * reach - looker.y) * 0.14
    if (Math.abs(x - looker.x) + Math.abs(y - looker.y) > 0.002) moving = true
    looker.x = x
    looker.y = y
    looker.el.style.setProperty("--look-x", x.toFixed(3))
    looker.el.style.setProperty("--look-y", y.toFixed(3))
  }
  frame = moving ? requestAnimationFrame(step) : 0
}

function look(x: number, y: number) {
  target = { x, y }
  if (!frame) frame = requestAnimationFrame(step)
}

function onPointer(event: PointerEvent) {
  pointerAt = performance.now()
  look(event.clientX, event.clientY)
}

/** Draws every face to a point, unless the visitor is moving the pointer. */
export function glance(x: number, y: number) {
  if (performance.now() - pointerAt > 1200) look(x, y)
}

export function useGaze<T extends HTMLElement | SVGElement>() {
  const ref = useRef<T>(null)
  useEffect(() => {
    const el = ref.current
    if (!el || matchMedia("(prefers-reduced-motion: reduce)").matches) return
    const looker: Looker = { el, x: 0, y: 0 }
    if (!lookers.size)
      window.addEventListener("pointermove", onPointer, { passive: true })
    lookers.add(looker)
    return () => {
      lookers.delete(looker)
      if (!lookers.size) window.removeEventListener("pointermove", onPointer)
    }
  }, [])
  return ref
}
