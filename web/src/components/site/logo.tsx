import { site } from "@/site.config"
import { cn } from "@/lib/utils"

export function Logo({ className }: { className?: string }) {
  return (
    <a
      href="#top"
      aria-label={`${site.name}, back to top`}
      className={cn(
        "group/logo flex items-center gap-2 rounded-full focus-ring",
        className
      )}
    >
      <img
        src="/icon.png"
        alt=""
        width={36}
        height={36}
        className="size-9 transition-transform duration-500 ease-[cubic-bezier(0.3,1.8,0.5,1)] group-hover/logo:-rotate-12"
      />
      <span className="font-heading text-[22px] font-extrabold tracking-[-0.03em]">
        {site.name}
      </span>
    </a>
  )
}
