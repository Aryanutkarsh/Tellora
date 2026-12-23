import type { ComponentProps } from "react"
import { buttonVariants } from "@/components/ui/button"
import { cn } from "@/lib/utils"

/** The site's pill-shaped call to action: a link with the shadcn button look. */
export function LinkButton({
  className,
  variant = "default",
  size = "lg",
  ...props
}: ComponentProps<"a"> & {
  variant?: "default" | "outline"
  size?: "lg" | "sm"
}) {
  return (
    <a
      className={cn(
        buttonVariants({ variant }),
        "rounded-full duration-200 active:scale-[0.98] [&_svg]:transition-transform",
        size === "lg"
          ? "h-12 gap-2 px-6 text-base hover:[&_svg]:translate-y-0.5"
          : "h-9 px-4 text-sm",
        variant === "default" &&
          "shadow-[inset_0_1px_0_rgb(255_255_255/0.22),0_8px_30px_-8px_rgb(139_92_255/0.7)] hover:bg-[#8557f5]",
        variant === "outline" &&
          "border-white/15 bg-white/[0.04] hover:bg-white/10",
        className
      )}
      {...props}
    />
  )
}
