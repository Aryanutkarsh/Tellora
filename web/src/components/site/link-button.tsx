import type { ComponentProps } from "react"
import { cn } from "@/lib/utils"

const VARIANTS = {
  ink: "bg-ink text-white hover:bg-ink-2",
  sun: "bg-sun text-ink hover:bg-[#ffd765]",
  outline: "border-2 border-current/30 hover:border-current",
}

/** The site's pill-shaped call to action. It squashes when pressed. */
export function LinkButton({
  className,
  variant = "ink",
  size = "lg",
  ...props
}: ComponentProps<"a"> & {
  variant?: keyof typeof VARIANTS
  size?: "lg" | "sm"
}) {
  return (
    <a
      className={cn(
        "group/link inline-flex shrink-0 items-center justify-center rounded-full font-semibold whitespace-nowrap focus-ring transition-[background-color,border-color,scale] duration-300 ease-[cubic-bezier(0.3,1.8,0.5,1)] hover:scale-[1.04] active:scale-x-[1.03] active:scale-y-[0.93] active:duration-75",
        size === "lg" ? "h-14 gap-2.5 px-7 text-lg" : "h-11 px-5 text-[15px]",
        VARIANTS[variant],
        className
      )}
      {...props}
    />
  )
}
