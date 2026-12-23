import { site } from "@/site.config"
import { cn } from "@/lib/utils"

export function Logo({ className }: { className?: string }) {
  return (
    <a
      href="#top"
      aria-label={`${site.name}, back to top`}
      className={cn(
        "-ml-1 flex items-center gap-1.5 rounded-lg focus-ring",
        className
      )}
    >
      <img src="/icon.png" alt="" width={36} height={36} className="size-9" />
      <span className="text-lg font-semibold tracking-[-0.02em]">
        {site.name}
      </span>
    </a>
  )
}
