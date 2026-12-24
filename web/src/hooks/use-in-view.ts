import { useEffect, useRef, useState } from "react"

/**
 * True while the element is on screen. Used to run animations only then.
 * With `once`, it stays true after the first time.
 */
export function useInView<T extends Element>(threshold = 0.25, once = false) {
  const ref = useRef<T>(null)
  const [inView, setInView] = useState(false)

  useEffect(() => {
    const el = ref.current
    if (!el) return
    const observer = new IntersectionObserver(
      ([entry]) => {
        setInView(entry.isIntersecting)
        if (once && entry.isIntersecting) observer.disconnect()
      },
      { threshold }
    )
    observer.observe(el)
    return () => observer.disconnect()
  }, [threshold, once])

  return [ref, inView] as const
}
