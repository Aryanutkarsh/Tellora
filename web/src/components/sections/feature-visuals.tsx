import {
  ArrowRight,
  Calendar,
  Camera,
  Check,
  File,
  Globe,
  Image,
  Mail,
  Map,
  MessageCircle,
  MousePointer2,
  Music,
  Phone,
  Smartphone,
  Zap,
} from "lucide-react"
import { Avatar, CallButton, MacBanner } from "@/components/mockups/atoms"
import { cn } from "@/lib/utils"

const HOME_ICONS = [
  { icon: Phone, tone: "bg-[#2fb57d]" },
  { icon: MessageCircle, tone: "bg-[#4a7dff]" },
  { icon: Camera, tone: "bg-[#51496f]" },
  { icon: Globe, tone: "bg-[#c98a1b]" },
  { icon: Mail, tone: "bg-[#e0486a]" },
  { icon: Map, tone: "bg-[#268f8a]" },
  { icon: Music, tone: "bg-violet" },
  { icon: Calendar, tone: "bg-[#4b2bbd]" },
]

function HomeGrid({ className }: { className?: string }) {
  return (
    <div className={cn("grid grid-cols-4 gap-2", className)}>
      {HOME_ICONS.map(({ icon: Icon, tone }, i) => (
        <span
          key={i}
          className={cn(
            "grid aspect-square place-items-center rounded-[28%] text-white",
            tone
          )}
        >
          <Icon className="size-1/2" />
        </span>
      ))}
    </div>
  )
}

export function NotificationsVisual() {
  const chip =
    "rounded-[8px] bg-white/14 px-2.5 py-1.5 text-xs font-medium whitespace-nowrap"
  return (
    <div className="relative mx-auto grid w-full max-w-[440px] grid-cols-[minmax(0,1fr)] gap-2.5">
      <MacBanner
        app="Messages"
        title="Priya"
        text="Are we still on for 7?"
        actions={<span className={chip}>Reply</span>}
        className="transition-transform duration-500 group-hover:-translate-y-1"
      />
      <MacBanner
        app="Sign-in"
        title="Verification code"
        text="482913 is your one-time code"
        actions={
          <span className={cn(chip, "bg-primary text-white")}>Copy Code</span>
        }
      />
      <MacBanner
        app="Parcels"
        title="Out for delivery"
        text="Arriving between 2 and 4 pm"
        className="opacity-60 transition-transform duration-500 group-hover:translate-y-1"
      />
    </div>
  )
}

export function CallVisual() {
  return (
    <div className="mx-auto w-full max-w-[300px] rounded-[20px] border border-white/14 bg-[#2a2440] p-3.5 shadow-[0_18px_50px_-12px_rgb(0_0_0/0.8)]">
      <p className="flex justify-between text-[11px] font-semibold text-muted-foreground">
        <span>TELLORA · PHONE</span>
        <span className="font-normal">Incoming call</span>
      </p>
      <div className="mt-2.5 flex items-center gap-3">
        <Avatar name="Mom" />
        <div className="min-w-0 flex-1">
          <p className="text-sm font-semibold">Mom</p>
          <p className="text-xs text-muted-foreground">Mobile</p>
        </div>
        <CallButton kind="decline" tabIndex={-1} />
        <CallButton kind="answer" tabIndex={-1} />
      </div>
    </div>
  )
}

export function ClipboardVisual() {
  const key =
    "grid size-12 place-items-center rounded-[11px] border border-white/16 bg-white/[0.06] text-lg shadow-[0_3px_0_rgb(255_255_255/0.08)]"
  return (
    <div className="flex items-center justify-center gap-4">
      <span className="flex gap-1.5">
        <span className={key}>⌘</span>
        <span className={key}>C</span>
      </span>
      <ArrowRight className="size-5 text-violet-soft transition-transform duration-300 group-hover:translate-x-1" />
      <span className="grid h-24 w-14 place-items-center rounded-[14px] border border-white/22 bg-ink">
        <span className="rounded-md bg-violet px-1.5 py-1 text-[10px] font-semibold text-white">
          Paste
        </span>
      </span>
    </div>
  )
}

export function FilesVisual() {
  return (
    <div className="mx-auto w-full max-w-[290px]">
      <div className="flex items-center gap-3">
        <File className="size-9 text-violet-soft" strokeWidth={1.2} />
        <div className="flex-1">
          <p className="text-sm font-medium">Trip-to-Hampi.mp4</p>
          <p className="text-xs text-muted-foreground">
            Reconnected · resuming at 64%
          </p>
        </div>
      </div>
      <div className="mt-3 flex h-1.5 gap-[3px]">
        <span className="w-[64%] rounded-full bg-violet" />
        <span className="relative flex-1 overflow-hidden rounded-full bg-white/12">
          <span className="absolute inset-0 origin-left scale-x-[0.2] bg-violet-soft transition-transform duration-1000 group-hover:scale-x-100" />
        </span>
      </div>
      <p className="mt-3 flex items-center gap-1.5 font-mono text-[11px] text-green">
        <Check className="size-3.5" /> SHA-256 checked on arrival
      </p>
    </div>
  )
}

export function MirrorVisual() {
  return (
    <div className="mx-auto w-[150px] translate-y-8 overflow-hidden rounded-t-[12px] border border-b-0 border-white/18 bg-[#1b162a]">
      <div className="flex h-6 items-center gap-1 px-2.5">
        <span className="size-1.5 rounded-full bg-[#ff5f57]" />
        <span className="size-1.5 rounded-full bg-[#febc2e]" />
        <span className="size-1.5 rounded-full bg-[#28c840]" />
        <span className="ml-auto text-[9px] text-muted-foreground">
          Phone Screen
        </span>
      </div>
      <div className="bg-[linear-gradient(200deg,#4b2bbd,#1a1238_70%)] px-3 pt-4 pb-5">
        <p className="text-3xl leading-none font-medium tracking-[-0.04em]">
          9:41
        </p>
        <HomeGrid className="mt-5" />
      </div>
    </div>
  )
}

export function RemoteVisual() {
  return (
    <div className="relative mx-auto h-32 w-full max-w-[260px]">
      <span className="absolute top-3 left-[34%] size-20 rounded-full border border-amber/25" />
      <span className="absolute top-[26px] left-[calc(34%+14px)] size-[52px] rounded-full border border-amber/50" />
      <span className="absolute top-[42px] left-[calc(34%+30px)] size-5 rounded-full bg-amber/80" />
      <MousePointer2
        className="absolute top-[50px] left-[calc(34%+40px)] size-9 fill-white text-ink transition-transform duration-500 group-hover:-translate-x-2 group-hover:-translate-y-1.5"
        strokeWidth={1.4}
      />
      <p className="absolute inset-x-0 bottom-0 text-center font-mono text-[11px] text-muted-foreground">
        tap · swipe · scroll · type
      </p>
    </div>
  )
}

export function DesktopVisual() {
  return (
    <div className="mx-auto w-full max-w-[480px] overflow-hidden rounded-[14px] border border-white/18 bg-[linear-gradient(150deg,#33217a,#120d28_65%)]">
      <div className="relative h-[180px]">
        <div className="absolute top-5 left-[7%] h-[118px] w-[46%] rounded-[10px] border border-white/14 bg-[#1b162a] p-3">
          <p className="text-[11px] font-semibold">Mail</p>
          <div className="mt-2.5 grid gap-2">
            {[88, 72, 80, 56].map((w) => (
              <span
                key={w}
                className="h-1.5 rounded-full bg-white/14"
                style={{ width: `${w}%` }}
              />
            ))}
          </div>
        </div>
        <div className="absolute top-11 right-[7%] w-[38%] rounded-[10px] border border-white/18 bg-[#241d3b] p-3 shadow-[0_20px_40px_-10px_#000] transition-transform duration-500 group-hover:-translate-x-3 group-hover:-translate-y-2">
          <p className="text-[11px] font-semibold">Gallery</p>
          <div className="mt-2 grid grid-cols-3 gap-1.5">
            {[
              "#8b5cff",
              "#268f8a",
              "#c98a1b",
              "#4a7dff",
              "#e0486a",
              "#4b2bbd",
            ].map((color) => (
              <span
                key={color}
                className="grid aspect-[16/10] place-items-center rounded-[4px]"
                style={{ background: color }}
              >
                <Image className="size-3 text-white/80" />
              </span>
            ))}
          </div>
        </div>
      </div>
      <div className="flex h-9 items-center justify-center gap-2 bg-black/40">
        {HOME_ICONS.slice(0, 6).map(({ icon: Icon, tone }, i) => (
          <span
            key={i}
            className={cn(
              "grid size-6 place-items-center rounded-[7px] text-white",
              tone
            )}
          >
            <Icon className="size-3.5" />
          </span>
        ))}
      </div>
    </div>
  )
}

export function FindVisual() {
  return (
    <div className="relative mx-auto grid size-36 place-items-center">
      {[0, 0.8, 1.6].map((delay) => (
        <span
          key={delay}
          className="absolute inset-0 animate-ring-out rounded-full border-2 border-red/70"
          style={{ animationDelay: `${delay}s` }}
        />
      ))}
      <span className="grid size-16 place-items-center rounded-[20px] bg-red text-ink">
        <Smartphone className="size-8" strokeWidth={1.7} />
      </span>
    </div>
  )
}

export function StatusVisual() {
  return (
    <div className="mx-auto w-full max-w-[300px]">
      <div className="flex items-end justify-between">
        <p className="text-6xl leading-none font-semibold tracking-[-0.05em] tabular-nums">
          82<span className="text-3xl text-muted-foreground">%</span>
        </p>
        <span className="rounded-full bg-white/10 px-3 py-1 text-sm font-semibold">
          5G
        </span>
      </div>
      <div className="mt-5 h-4 rounded-full bg-white/10 p-[3px]">
        <div className="h-full w-[82%] rounded-full bg-green" />
      </div>
      <p className="mt-3 flex items-center gap-1.5 text-sm text-green">
        <Zap className="size-4 fill-current" /> Charging
      </p>
    </div>
  )
}
