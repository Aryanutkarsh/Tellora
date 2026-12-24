import type { ComponentProps, ReactNode } from "react"
import {
  BatteryMedium,
  Calendar,
  Mail,
  MessageCircle,
  Package,
  Phone,
  PhoneOff,
  ShieldCheck,
  Signal,
  Wifi,
  Zap,
  type LucideIcon,
} from "lucide-react"
import { cn } from "@/lib/utils"

export type SampleApp = "Messages" | "Mail" | "Parcels" | "Calendar" | "Sign-in"

const APPS: Record<SampleApp, { icon: LucideIcon; className: string }> = {
  Messages: { icon: MessageCircle, className: "bg-[#2fb57d]" },
  Mail: { icon: Mail, className: "bg-[#4a7dff]" },
  Parcels: { icon: Package, className: "bg-[#c98a1b]" },
  Calendar: { icon: Calendar, className: "bg-[#e0486a]" },
  "Sign-in": { icon: ShieldCheck, className: "bg-violet" },
}

export function AppIcon({
  app,
  className,
}: {
  app: SampleApp
  className?: string
}) {
  const { icon: Icon, className: tone } = APPS[app]
  return (
    <span
      className={cn(
        "grid size-9 shrink-0 place-items-center rounded-[9px] text-white",
        tone,
        className
      )}
    >
      <Icon className="size-[55%]" strokeWidth={2.2} />
    </span>
  )
}

/** The push button used inside the Mac app mockups. */
export function MacButton({
  className,
  tone = "plain",
  ...props
}: ComponentProps<"button"> & { tone?: "plain" | "primary" | "quiet" }) {
  return (
    <button
      type="button"
      className={cn(
        "inline-flex h-7 shrink-0 items-center justify-center gap-1.5 rounded-[7px] px-2.5 text-xs font-medium whitespace-nowrap focus-ring transition-colors disabled:opacity-45 [&_svg]:size-3.5",
        tone === "plain" && "bg-white/10 hover:bg-white/16",
        tone === "primary" && "bg-primary text-white hover:bg-[#8557f5]",
        tone === "quiet" &&
          "text-muted-foreground hover:bg-white/8 hover:text-foreground",
        className
      )}
      {...props}
    />
  )
}

/** A macOS notification banner from Tellora. */
export function MacBanner({
  app,
  title,
  text,
  actions,
  className,
}: {
  app: SampleApp
  title: string
  text: string
  actions?: ReactNode
  className?: string
}) {
  return (
    <div
      className={cn(
        "app-ui flex items-center gap-3 rounded-[18px] border border-white/14 bg-[#2a2440] p-3 text-left shadow-[0_16px_36px_-14px_rgb(28_15_63/0.8)]",
        className
      )}
    >
      <AppIcon app={app} className="size-10" />
      <div className="min-w-0 flex-1">
        <p className="truncate text-[13px] font-semibold">{title}</p>
        <p className="line-clamp-2 text-[13px] leading-snug text-foreground/75">
          {text}
        </p>
      </div>
      {actions}
    </div>
  )
}

export function Avatar({
  name,
  className,
}: {
  name: string
  className?: string
}) {
  return (
    <span
      className={cn(
        "grid size-10 shrink-0 place-items-center rounded-full bg-violet-deep text-base font-medium text-white",
        className
      )}
    >
      {name[0]}
    </span>
  )
}

export function CallButton({
  kind,
  className,
  ...props
}: ComponentProps<"button"> & { kind: "answer" | "decline" | "end" }) {
  const Icon = kind === "answer" ? Phone : PhoneOff
  const label = { answer: "Answer", decline: "Decline", end: "Hang up" }[kind]
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      className={cn(
        "grid size-10 shrink-0 place-items-center rounded-full focus-ring transition-[filter,scale] hover:brightness-110 active:scale-95",
        kind === "answer" ? "bg-green text-ink" : "bg-red text-ink",
        className
      )}
      {...props}
    >
      <Icon className="size-[18px]" fill="currentColor" strokeWidth={1.5} />
    </button>
  )
}

export function BatteryGauge({
  level,
  charging = false,
  className,
}: {
  level: number
  charging?: boolean
  className?: string
}) {
  return (
    <span className={cn("inline-flex items-center gap-1.5", className)}>
      <span className="font-semibold tabular-nums">{level}%</span>
      <span className="relative flex h-[17px] w-9 items-center rounded-[5px] border-[1.5px] border-white/45 p-[2px]">
        <span
          className={cn(
            "h-full rounded-[2px]",
            level <= 15 && !charging ? "bg-red" : "bg-green"
          )}
          style={{ width: `${level}%` }}
        />
        {charging && (
          <Zap className="absolute inset-0 m-auto size-3 fill-white text-ink" />
        )}
      </span>
      <span className="-ml-1 h-1.5 w-[2.5px] rounded-full bg-white/45" />
    </span>
  )
}

export function PhoneStatusBar({ className }: { className?: string }) {
  return (
    <div
      className={cn(
        "flex items-center justify-between text-[11px] font-medium",
        className
      )}
    >
      <span className="tabular-nums">9:41</span>
      <span className="flex items-center gap-1">
        <Wifi className="size-3" strokeWidth={2.6} />
        <Signal className="size-3" strokeWidth={2.6} />
        <BatteryMedium className="size-4" />
      </span>
    </div>
  )
}

/** A made-up pattern that looks like a QR code. It doesn't scan to anything. */
export function SampleQr({ className }: { className?: string }) {
  const n = 25
  const finder = (x: number, y: number) =>
    (x < 8 && y < 8) || (x > n - 9 && y < 8) || (x < 8 && y > n - 9)
  let path = ""
  let seed = 7
  for (let y = 0; y < n; y++) {
    for (let x = 0; x < n; x++) {
      seed = (seed * 16807) % 2147483647
      if (!finder(x, y) && seed % 100 < 48) path += `M${x} ${y}h1v1h-1z`
    }
  }
  return (
    <svg
      viewBox={`-1.5 -1.5 ${n + 3} ${n + 3}`}
      className={cn("rounded-xl bg-white text-[#120d24]", className)}
      aria-hidden="true"
    >
      <path d={path} fill="currentColor" shapeRendering="crispEdges" />
      {[
        [0, 0],
        [n - 7, 0],
        [0, n - 7],
      ].map(([x, y]) => (
        <g key={`${x}-${y}`}>
          <rect
            x={x + 0.5}
            y={y + 0.5}
            width="6"
            height="6"
            rx="1.2"
            fill="none"
            stroke="currentColor"
          />
          <rect
            x={x + 2}
            y={y + 2}
            width="3"
            height="3"
            rx="0.6"
            fill="currentColor"
          />
        </g>
      ))}
    </svg>
  )
}
