import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

export function ScreenHeader({
  title,
  subtitle,
  action,
}: {
  title: string
  subtitle: string
  action?: ReactNode
}) {
  return (
    <div className="flex items-start justify-between gap-4">
      <div>
        <h3 className="text-2xl font-bold tracking-[-0.02em]">{title}</h3>
        <p className="mt-1 text-[13px] text-pretty text-muted-foreground">
          {subtitle}
        </p>
      </div>
      {action}
    </div>
  )
}

export function Card({
  className,
  children,
}: {
  className?: string
  children: ReactNode
}) {
  return (
    <div className={cn("rounded-[14px] bg-white/[0.055]", className)}>
      {children}
    </div>
  )
}

export function GroupTitle({
  children,
  action,
}: {
  children: ReactNode
  action?: ReactNode
}) {
  return (
    <div className="mt-6 mb-2.5 flex h-7 items-center justify-between">
      <h4 className="text-base font-bold">{children}</h4>
      {action}
    </div>
  )
}

/** Announces the result of a demo action to screen readers. */
export function Status({ children }: { children: ReactNode }) {
  return (
    <p role="status" className="sr-only">
      {children}
    </p>
  )
}
