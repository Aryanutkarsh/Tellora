import type { CSSProperties, ReactNode } from "react"
import { useInView } from "@/hooks/use-in-view"
import { cn } from "@/lib/utils"
import { Reveal } from "./reveal"

export type Tone =
  "white" | "lilac" | "sun" | "mint" | "coral" | "grape" | "ink"

/** Full class names, so Tailwind and the reader can find them. */
const TONES: Record<Tone, string> = {
  white: "tone-white",
  lilac: "tone-lilac",
  sun: "tone-sun",
  mint: "tone-mint",
  coral: "tone-coral",
  grape: "tone-grape",
  ink: "tone-ink",
}

export function Container({
  className,
  children,
}: {
  className?: string
  children: ReactNode
}) {
  return (
    <div
      className={cn("mx-auto w-full max-w-[1240px] px-5 sm:px-8", className)}
    >
      {children}
    </div>
  )
}

/** A flat colour panel whose rounded top overlaps the panel before it. */
export function Section({
  id,
  tone,
  className,
  children,
}: {
  id: string
  tone: Tone
  className?: string
  children: ReactNode
}) {
  return (
    <section
      id={id}
      aria-labelledby={`${id}-title`}
      className={cn(
        "relative -mt-(--panel-r) rounded-t-(--panel-r) pt-24 pb-[calc(6rem+var(--panel-r))] sm:pt-32 sm:pb-[calc(8rem+var(--panel-r))]",
        TONES[tone],
        className
      )}
    >
      <Container>{children}</Container>
    </section>
  )
}

export function SectionHeading({
  id,
  lines,
  children,
  align = "left",
  className,
}: {
  /** The section's id; the heading becomes its accessible name. */
  id: string
  /** Each line rises into place in turn. */
  lines: string[]
  children?: ReactNode
  align?: "left" | "center"
  className?: string
}) {
  const [ref, seen] = useInView<HTMLHeadingElement>(0.3, true)
  return (
    <div
      className={cn(
        "max-w-6xl",
        align === "center" && "mx-auto text-center",
        className
      )}
    >
      <h2
        ref={ref}
        id={`${id}-title`}
        data-in={seen}
        className="display text-[clamp(2.5rem,6.4vw,5rem)]"
      >
        {lines.map((line, i) => (
          <span
            key={line}
            className="rise-line"
            style={{ "--i": i } as CSSProperties}
          >
            <span>{line} </span>
          </span>
        ))}
      </h2>
      {children && (
        <Reveal delay={0.15}>
          <p
            className={cn(
              "mt-5 max-w-2xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl",
              align === "center" && "mx-auto text-balance"
            )}
          >
            {children}
          </p>
        </Reveal>
      )}
    </div>
  )
}
