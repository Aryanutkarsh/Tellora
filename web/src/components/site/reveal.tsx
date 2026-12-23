import type { ReactNode } from "react"
import AnimatedContent from "@/components/AnimatedContent"

/** Fades content up once as it scrolls into view (React Bits AnimatedContent). */
export function Reveal({
  children,
  className,
  delay = 0,
}: {
  children: ReactNode
  className?: string
  delay?: number
}) {
  return (
    <AnimatedContent
      className={className}
      distance={32}
      duration={0.9}
      threshold={0.1}
      delay={delay}
    >
      {children}
    </AnimatedContent>
  )
}
