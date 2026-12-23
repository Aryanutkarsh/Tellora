import { useState } from "react"
import {
  Bell,
  BellRing,
  Folder,
  MonitorSmartphone,
  Phone,
  Smartphone,
  VolumeX,
  type LucideIcon,
} from "lucide-react"
import { BatteryGauge, MacButton } from "@/components/mockups/atoms"
import { cn } from "@/lib/utils"
import type { CallState, DemoSection } from "../data"
import { Card, ScreenHeader, Status } from "../parts"

function Tile({
  icon: Icon,
  title,
  value,
  detail,
  tint,
  onClick,
}: {
  icon: LucideIcon
  title: string
  value: string
  detail: string
  tint?: string
  onClick: () => void
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="flex flex-col items-start rounded-[14px] bg-white/[0.055] p-4 text-left focus-ring transition-colors hover:bg-white/[0.09]"
    >
      <span className="flex items-center gap-2 text-[13px] text-muted-foreground">
        <Icon className={cn("size-4", tint)} />
        {title}
      </span>
      <span className="mt-2 block text-xl font-semibold tabular-nums">
        {value}
      </span>
      <span className="mt-1 block text-xs text-muted-foreground">{detail}</span>
    </button>
  )
}

export function OverviewScreen({
  notificationCount,
  latestApp,
  call,
  onNavigate,
}: {
  notificationCount: number
  latestApp?: string
  call: CallState
  onNavigate: (section: DemoSection) => void
}) {
  const [ringing, setRinging] = useState(false)
  const [mirroring, setMirroring] = useState(false)

  return (
    <>
      <ScreenHeader title="Overview" subtitle="Your phone, on your Mac." />
      <Card className="mt-5 flex flex-wrap items-center gap-x-4 gap-y-4 p-4 @xl:p-5">
        <span
          className={cn(
            "grid size-14 place-items-center rounded-[14px] bg-white/8 transition-colors",
            ringing && "bg-amber/20 text-amber"
          )}
        >
          <Smartphone className="size-7" strokeWidth={1.4} />
        </span>
        <div className="min-w-0 flex-1">
          <p className="text-lg font-semibold">Galaxy S24</p>
          <p className="flex items-center gap-1.5 text-[13px] text-muted-foreground">
            <span className="size-2 shrink-0 rounded-full bg-green" />
            {ringing
              ? "Ringing at full volume…"
              : mirroring
                ? "Showing the phone's screen"
                : "Connected · Wi-Fi · encrypted"}
          </p>
        </div>
        <div className="flex w-full flex-wrap items-center justify-between gap-3 @xl:w-auto @xl:flex-col @xl:items-end">
          <div className="flex gap-1.5">
            <MacButton
              aria-pressed={mirroring}
              onClick={() => setMirroring((on) => !on)}
            >
              <MonitorSmartphone />
              {mirroring ? "Stop Mirroring" : "Mirror Screen"}
            </MacButton>
            <MacButton
              aria-pressed={ringing}
              className={cn(ringing && "bg-red/20 text-red hover:bg-red/30")}
              onClick={() => setRinging((on) => !on)}
            >
              {ringing ? <VolumeX /> : <BellRing />}
              {ringing ? "Stop Ringing" : "Ring Phone"}
            </MacButton>
          </div>
          <div className="flex items-center gap-2.5 text-[15px]">
            <span className="rounded-full bg-white/10 px-2 py-0.5 text-[11px] font-semibold">
              5G
            </span>
            <BatteryGauge level={82} />
          </div>
        </div>
      </Card>
      <div className="mt-3 grid grid-cols-1 gap-3 @md:grid-cols-3">
        <Tile
          icon={Bell}
          title="Notifications"
          value={notificationCount ? String(notificationCount) : "None"}
          detail={latestApp ? `Latest: ${latestApp}` : "You're all caught up"}
          tint={notificationCount ? "text-violet-soft" : undefined}
          onClick={() => onNavigate("Notifications")}
        />
        <Tile
          icon={Phone}
          title="CallBridge"
          value={
            { ringing: "Ringing", active: "On call", none: "No call" }[call]
          }
          detail={call === "none" ? "Answer and decline from the Mac" : "Priya"}
          tint={call === "none" ? undefined : "text-green"}
          onClick={() => onNavigate("CallBridge")}
        />
        <Tile
          icon={Folder}
          title="Files"
          value="Idle"
          detail="Drop files to send to the phone"
          onClick={() => onNavigate("File Transfer")}
        />
      </div>
      <p className="mt-4 text-[11px] text-muted-foreground/80">
        This Mac · 192.168.1.24 · port 8765
      </p>
      <Status>{ringing ? "The sample phone is ringing" : ""}</Status>
    </>
  )
}
