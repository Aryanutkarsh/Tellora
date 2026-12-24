import type { CSSProperties, ReactNode } from "react"
import {
  Calendar,
  Camera,
  Check,
  Globe,
  Image,
  Mail,
  Map,
  MessageCircle,
  MousePointer2,
  Music,
  Phone,
  Zap,
} from "lucide-react"
import { PhoneBuddy } from "@/components/buddies/buddies"
import { FileThing } from "@/components/buddies/objects"
import { Avatar, CallButton, MacBanner } from "@/components/mockups/atoms"
import { CountUp } from "@/components/site/count-up"
import { useInView } from "@/hooks/use-in-view"
import { cn } from "@/lib/utils"

/** A looping animation. Without motion, the element rests in its end state. */
const loop = (name: string, seconds: number, delay = 0): CSSProperties => ({
  animation: `${name} ${seconds}s cubic-bezier(0.3, 0.8, 0.3, 1) ${delay}s infinite both`,
})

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

function HomeGrid() {
  return (
    <div className="grid grid-cols-4 gap-1.5">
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

const chip = "rounded-[8px] px-2.5 py-1.5 text-xs font-medium whitespace-nowrap"

export function NotificationsVisual() {
  return (
    <div className="mx-auto grid w-full max-w-[460px] grid-cols-[minmax(0,1fr)] gap-2.5 pt-4">
      <div style={loop("drop-in", 8, 1.1)}>
        <MacBanner
          app="Messages"
          title="Priya"
          text="Are we still on for 7?"
          actions={<span className={cn(chip, "bg-white/14")}>Reply</span>}
        />
      </div>
      <div style={loop("drop-in", 8, 0.55)}>
        <MacBanner
          app="Sign-in"
          title="Verification code"
          text="482913 is your one-time code"
          actions={
            <span
              className={cn(chip, "relative bg-primary text-white")}
              style={loop("press", 8, 0.55)}
            >
              Copy Code
              <span
                className="absolute inset-0 grid place-items-center rounded-[8px] bg-green text-ink opacity-0"
                style={loop("show-late", 8, 0.55)}
              >
                Copied
              </span>
            </span>
          }
        />
      </div>
      <div style={loop("drop-in", 8)}>
        <MacBanner
          app="Parcels"
          title="Out for delivery"
          text="Arriving between 2 and 4 pm"
        />
      </div>
    </div>
  )
}

export function CallVisual() {
  return (
    <div className="relative mx-auto h-full w-full max-w-[380px]">
      <div
        className="absolute top-10 left-3 w-[150px] origin-bottom"
        style={
          {
            "--lean": "-8deg",
            transform: "rotate(-8deg)",
            ...loop("ring-shake", 3),
          } as CSSProperties
        }
      >
        <PhoneBuddy mood="alert" className="w-full" />
      </div>
      <div className="app-ui absolute right-0 bottom-7 w-[264px] rounded-[20px] border border-white/14 bg-[#2a2440] p-3.5 shadow-[0_18px_40px_-14px_rgb(28_15_63/0.8)]">
        <p className="flex justify-between text-[11px] font-semibold text-muted-foreground">
          <span>Tellora</span>
          <span className="font-normal">Incoming call</span>
        </p>
        <div className="mt-2.5 flex items-center gap-2.5">
          <Avatar name="Mom" />
          <div className="min-w-0 flex-1">
            <p className="text-sm font-semibold">Mom</p>
            <p className="text-xs text-muted-foreground">Mobile</p>
          </div>
          <CallButton kind="decline" tabIndex={-1} />
          <span className="animate-bob" style={{ animationDuration: "1s" }}>
            <CallButton kind="answer" tabIndex={-1} />
          </span>
        </div>
      </div>
    </div>
  )
}

function Key({ children, delay }: { children: ReactNode; delay: number }) {
  return (
    <span
      className="grid size-[58px] place-items-center rounded-[16px] bg-white font-app text-[22px] font-medium shadow-[0_6px_0_var(--key-side)]"
      style={
        {
          "--key-side": "#d99a10",
          ...loop("key-down", 5, delay),
        } as CSSProperties
      }
    >
      {children}
    </span>
  )
}

export function ClipboardVisual() {
  return (
    <div className="mx-auto flex h-full w-full max-w-[320px] items-center justify-between pt-6">
      <span className="flex gap-2">
        <Key delay={0}>⌘</Key>
        <Key delay={0.12}>C</Key>
      </span>
      <span className="relative mt-16 block w-[126px] self-start">
        <PhoneBuddy mood="happy" className="w-full" />
        <span
          className="absolute top-[56%] left-[12%] rounded-[14px] bg-white px-3 py-2 text-[13px] font-bold text-ink"
          style={loop("clip-fly", 5)}
        >
          See you at 7
        </span>
      </span>
    </div>
  )
}

export function FilesVisual() {
  return (
    <div className="mx-auto w-full max-w-[300px] pt-6">
      <div className="flex items-end gap-4">
        <span className="-rotate-6 animate-bob">
          <FileThing />
        </span>
        <div className="min-w-0 pb-1">
          <p className="text-lg leading-tight font-bold">Trip-to-Hampi.mp4</p>
          <p className="text-sm text-muted-foreground">
            Reconnected, resuming at 64%
          </p>
        </div>
      </div>
      <div className="relative mt-6 h-5 overflow-hidden rounded-full bg-white">
        <span
          className="absolute inset-0 origin-left rounded-full bg-grape"
          style={loop("resume", 6)}
        />
        <span className="absolute inset-y-0 left-[64%] w-1 bg-lilac" />
      </div>
      <p className="mt-3.5 flex items-center gap-2 text-sm font-semibold">
        <span
          className="grid size-6 place-items-center rounded-full bg-mint"
          style={loop("check-pop", 6)}
        >
          <Check className="size-4" strokeWidth={3} />
        </span>
        SHA-256 checked on arrival
      </p>
    </div>
  )
}

/** One phone screen with two pages. Both copies swipe on the same clock. */
function SwipingScreen() {
  return (
    <div className="overflow-hidden bg-mint text-ink">
      <div className="flex w-[200%]" style={loop("swipe", 6)}>
        <div className="w-1/2 px-3 pt-4 pb-6">
          <p className="font-app text-[30px] leading-none font-semibold tracking-[-0.04em]">
            9:41
          </p>
          <div className="mt-4">
            <HomeGrid />
          </div>
        </div>
        <div className="grid w-1/2 grid-cols-2 content-start gap-1.5 p-3">
          {[
            "#ff7a66",
            "#5b2ce6",
            "#ffcb3d",
            "#8fd3ff",
            "#ffffff",
            "#1c0f3f",
          ].map((color) => (
            <span
              key={color}
              className="aspect-[4/3] rounded-[7px]"
              style={{ background: color }}
            />
          ))}
        </div>
      </div>
    </div>
  )
}

export function MirrorVisual() {
  return (
    <div className="mx-auto flex h-full w-full max-w-[330px] items-end justify-between gap-5 pt-10">
      <div className="w-[34%] overflow-hidden rounded-t-[20px] border-[5px] border-b-0 border-[#0f0726] outline-2 outline-white/25">
        <SwipingScreen />
      </div>
      <div className="mb-8 w-[54%] overflow-hidden rounded-[14px] outline-2 outline-white/25">
        <div className="flex h-7 items-center gap-1.5 bg-[#3a2a70] px-2.5">
          <span className="size-2 rounded-full bg-[#ff5f57]" />
          <span className="size-2 rounded-full bg-[#febc2e]" />
          <span className="size-2 rounded-full bg-[#28c840]" />
          <span className="ml-auto font-app text-[11px] text-white/85">
            Phone Screen
          </span>
        </div>
        <SwipingScreen />
      </div>
    </div>
  )
}

export function RemoteVisual() {
  return (
    <div className="relative mx-auto h-full w-[210px]">
      <PhoneBuddy mood="happy" className="absolute top-12 left-0 w-full" />
      <span
        className="absolute top-[176px] left-[102px] size-24 rounded-full border-[6px] border-grape opacity-0"
        style={loop("tap", 6)}
      />
      <MousePointer2
        className="absolute top-[212px] left-[140px] size-14 fill-white text-ink"
        strokeWidth={1.8}
        style={loop("cursor-tour", 6)}
      />
    </div>
  )
}

export function DesktopVisual() {
  return (
    <div className="mx-auto mt-10 w-full max-w-[500px] overflow-hidden rounded-t-[20px] border-[6px] border-b-0 border-ink bg-grape text-white">
      <div className="relative h-[206px]">
        <div className="absolute top-6 left-[6%] h-[124px] w-[44%] rounded-[12px] bg-white p-3.5 text-ink">
          <p className="text-[13px] font-bold">Mail</p>
          <div className="mt-2.5 grid gap-2">
            {[88, 72, 80, 56].map((w) => (
              <span
                key={w}
                className="h-2 rounded-full bg-lilac"
                style={{ width: `${w}%` }}
              />
            ))}
          </div>
        </div>
        <div
          className="absolute top-14 right-[5%] w-[38%] rounded-[12px] bg-sun p-3.5 text-ink"
          style={loop("window-drag", 6)}
        >
          <p className="text-[13px] font-bold">Gallery</p>
          <div className="mt-2 grid grid-cols-3 gap-1.5">
            {[
              "#5b2ce6",
              "#ff7a66",
              "#2aa877",
              "#8fd3ff",
              "#1c0f3f",
              "#9c84ea",
            ].map((color) => (
              <span
                key={color}
                className="grid aspect-[16/11] place-items-center rounded-[5px]"
                style={{ background: color }}
              >
                <Image className="size-3.5 text-white/90" />
              </span>
            ))}
          </div>
          <MousePointer2 className="absolute -top-1 right-4 size-7 fill-white text-ink" />
        </div>
      </div>
      <div className="flex h-11 items-center justify-center gap-2 bg-ink">
        {HOME_ICONS.slice(0, 6).map(({ icon: Icon, tone }, i) => (
          <span
            key={i}
            className={cn(
              "grid size-7 place-items-center rounded-[8px] text-white",
              tone
            )}
          >
            <Icon className="size-4" />
          </span>
        ))}
      </div>
    </div>
  )
}

/** The phone, ringing between the sofa cushions. */
export function FindVisual() {
  return (
    <div className="relative mx-auto h-full w-full max-w-[440px]">
      {[0, 0.8, 1.6].map((delay) => (
        <span
          key={delay}
          className="absolute top-5 left-1/2 -ml-[115px] size-[230px] animate-ring-out rounded-full border-[5px] border-sun"
          style={{ animationDelay: `${delay}s` }}
        />
      ))}
      <div
        className="absolute top-7 left-1/2 -ml-[72px] w-[144px] origin-bottom"
        style={
          {
            "--lean": "9deg",
            transform: "rotate(9deg)",
            ...loop("ring-shake", 2.4),
          } as CSSProperties
        }
      >
        <PhoneBuddy mood="alert" className="w-full" />
      </div>
      <svg
        viewBox="0 0 440 120"
        className="absolute inset-x-0 -bottom-1 w-full overflow-visible"
      >
        <path
          d="M-90 120V46q0-34 38-34 120-14 246 2 34 2 34 36v70z"
          fill="#9c84ea"
        />
        <path d="M-90 120V96q180 16 318-4v28z" fill="#7d63d6" />
        <path
          d="M214 120V56q0-36 36-38 130-14 242 0 38 2 38 38v64z"
          fill="#c9b8ff"
        />
        <path d="M214 120v-20q170 14 316-4v24z" fill="#a690ee" />
      </svg>
    </div>
  )
}

export function StatusVisual() {
  const [ref, seen] = useInView<HTMLDivElement>(0.6, true)
  return (
    <div ref={ref} className="mx-auto w-full max-w-[400px] pt-8">
      <div className="flex items-end justify-between">
        <p className="font-heading text-[92px] leading-[0.8] font-extrabold tracking-[-0.05em] tabular-nums">
          <CountUp value={82} />
          <span className="text-5xl">%</span>
        </p>
        <span className="rounded-full bg-ink px-4 py-1.5 text-lg font-bold text-white">
          5G
        </span>
      </div>
      <div className="mt-7 flex items-center gap-1.5">
        <div className="h-[74px] flex-1 rounded-[24px] border-[6px] border-ink p-1.5">
          <div
            className="relative h-full w-[82%] origin-left rounded-[13px] bg-white"
            style={
              seen
                ? {
                    animation:
                      "charge 1.6s cubic-bezier(0.2, 0.8, 0.2, 1) both",
                  }
                : undefined
            }
          />
        </div>
        <span className="h-7 w-2.5 rounded-r-full bg-ink" />
      </div>
      <p className="mt-3.5 flex items-center gap-1.5 text-lg font-bold">
        <Zap className="size-5 fill-current" /> Charging
      </p>
    </div>
  )
}
