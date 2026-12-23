import type { ComponentType, CSSProperties } from "react"
import {
  BatteryCharging,
  Bell,
  BellRing,
  Clipboard,
  FolderSync,
  Monitor,
  MousePointerClick,
  PhoneCall,
  ScreenShare,
  type LucideIcon,
} from "lucide-react"
import SpotlightCard from "@/components/SpotlightCard"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { cn } from "@/lib/utils"
import {
  CallVisual,
  ClipboardVisual,
  DesktopVisual,
  FilesVisual,
  FindVisual,
  MirrorVisual,
  NotificationsVisual,
  RemoteVisual,
  StatusVisual,
} from "./feature-visuals"

type Feature = {
  title: string
  text: string
  note?: string
  icon: LucideIcon
  visual: ComponentType
  /** Colour of the icon and of the light that follows the pointer. */
  tint: string
  className: string
}

const FEATURES: Feature[] = [
  {
    title: "Notifications",
    text: "Receive Android notifications as native macOS banners. Reply, dismiss, mute individual apps and copy verification codes directly from your Mac.",
    icon: Bell,
    visual: NotificationsVisual,
    tint: "#8b5cff",
    className: "md:col-span-2 lg:col-span-7",
  },
  {
    title: "CallBridge",
    text: "See incoming and outgoing SIM calls on your Mac. Answer, decline or hang up without reaching for your phone.",
    note: "Call audio stays on the phone.",
    icon: PhoneCall,
    visual: CallVisual,
    tint: "#3ddc97",
    className: "md:col-span-2 lg:col-span-5",
  },
  {
    title: "Shared Clipboard",
    text: "Copy text and images on your Mac and paste them on Android. Send selected phone text to your Mac, and look back through your clipboard history.",
    icon: Clipboard,
    visual: ClipboardVisual,
    tint: "#bba3ff",
    className: "lg:col-span-4",
  },
  {
    title: "File Transfer",
    text: "Transfer files in both directions. Transfers resume after connection interruptions, and received files are verified using SHA-256.",
    icon: FolderSync,
    visual: FilesVisual,
    tint: "#8b5cff",
    className: "lg:col-span-4",
  },
  {
    title: "Screen Mirroring",
    text: "View your Android screen live on your Mac, with Smooth and Sharp quality options and up to 60 fps.",
    icon: ScreenShare,
    visual: MirrorVisual,
    tint: "#bba3ff",
    className: "lg:col-span-4",
  },
  {
    title: "Remote Control",
    text: "Use your Android phone from your Mac with a mouse and keyboard. Tap, swipe, scroll and type.",
    note: "Starts over USB with USB debugging on, then works without the cable.",
    icon: MousePointerClick,
    visual: RemoteVisual,
    tint: "#ffc53d",
    className: "lg:col-span-5",
  },
  {
    title: "Desktop Mode",
    text: "Experience a separate resizable desktop for your phone on your Mac. Samsung DeX integration is supported on Samsung Galaxy phones.",
    note: "Starts the same way as remote control.",
    icon: Monitor,
    visual: DesktopVisual,
    tint: "#8b5cff",
    className: "lg:col-span-7",
  },
  {
    title: "Find My Phone",
    text: "Ring your phone at full alarm volume, even when silent or vibrating.",
    icon: BellRing,
    visual: FindVisual,
    tint: "#ff5c7a",
    className: "lg:col-span-6",
  },
  {
    title: "Phone Status",
    text: "Monitor battery level, charging status and mobile network information directly from your Mac.",
    icon: BatteryCharging,
    visual: StatusVisual,
    tint: "#3ddc97",
    className: "lg:col-span-6",
  },
]

function FeatureCard({
  title,
  text,
  note,
  icon: Icon,
  visual: Visual,
  tint,
}: Feature) {
  return (
    <SpotlightCard
      spotlightColor={tint}
      intensity={0.16}
      spotlightSize={320}
      proximity={0}
      flare={false}
      className="group flex h-full flex-col rounded-[22px]! p-0!"
      style={
        {
          "--spotlight-card-surface": "#0e0b1c",
          "--spotlight-card-border": "rgb(238 234 255 / 0.1)",
          "--spotlight-card-shadow": "none",
        } as CSSProperties
      }
    >
      <div
        aria-hidden="true"
        className="flex h-[262px] shrink-0 flex-col justify-center overflow-hidden px-6 pt-8"
      >
        <Visual />
      </div>
      <div className="relative bg-[linear-gradient(transparent,#0e0b1c_22px)] p-6 pt-8 sm:p-8">
        <h3 className="flex items-center gap-2.5 text-xl font-semibold tracking-[-0.02em]">
          <Icon className="size-5" style={{ color: tint }} />
          {title}
        </h3>
        <p className="mt-2.5 max-w-[52ch] leading-relaxed text-pretty text-muted-foreground">
          {text}
        </p>
        {note && (
          <p className="mt-2 text-sm text-pretty text-foreground/80">{note}</p>
        )}
      </div>
    </SpotlightCard>
  )
}

export function Features() {
  return (
    <Section id="features" className="border-t border-line">
      <SectionHeading
        id="features"
        title={
          <>
            What you need from your phone.
            <br />
            Now on your Mac.
          </>
        }
      />
      <div className="mt-14 grid gap-4 sm:mt-16 md:grid-cols-2 lg:grid-cols-12">
        {FEATURES.map((feature) => (
          <Reveal
            key={feature.title}
            className={cn("min-w-0", feature.className)}
          >
            <FeatureCard {...feature} />
          </Reveal>
        ))}
      </div>
    </Section>
  )
}
