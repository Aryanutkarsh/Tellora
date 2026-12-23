import type { ReactNode } from "react"
import { cn } from "@/lib/utils"
import { Reveal } from "./reveal"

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

export function Section({
  id,
  className,
  children,
}: {
  id?: string
  className?: string
  children: ReactNode
}) {
  return (
    <section
      id={id}
      aria-labelledby={id ? `${id}-title` : undefined}
      className={cn("relative py-24 sm:py-32 lg:py-40", className)}
    >
      <Container>{children}</Container>
    </section>
  )
}

export function SectionHeading({
  id,
  title,
  children,
  align = "left",
  className,
}: {
  /** The section's id; the heading becomes its accessible name. */
  id?: string
  title: ReactNode
  children?: ReactNode
  align?: "left" | "center"
  className?: string
}) {
  return (
    <Reveal
      className={cn(
        "max-w-4xl",
        align === "center" && "mx-auto text-center",
        className
      )}
    >
      <h2
        id={id ? `${id}-title` : undefined}
        className="text-[clamp(2.05rem,5.4vw,4.25rem)] display"
      >
        {title}
      </h2>
      {children && (
        <p
          className={cn(
            "mt-5 max-w-2xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl",
            align === "center" && "mx-auto text-balance"
          )}
        >
          {children}
        </p>
      )}
    </Reveal>
  )
}
