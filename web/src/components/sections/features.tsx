import type { ComponentType } from "react"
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
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { useInView } from "@/hooks/use-in-view"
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
  /** The card's flat colour, and its width in the grid. */
  className: string
}

const FEATURES: Feature[] = [
  {
    title: "Notifications",
    text: "Receive Android notifications as native macOS banners. Reply, dismiss, mute individual apps and copy verification codes directly from your Mac.",
    icon: Bell,
    visual: NotificationsVisual,
    className: "tone-grape md:col-span-2 lg:col-span-7",
  },
  {
    title: "CallBridge",
    text: "See incoming and outgoing SIM calls on your Mac. Answer, decline or hang up without reaching for your phone.",
    note: "Call audio stays on the phone.",
    icon: PhoneCall,
    visual: CallVisual,
    className: "tone-coral md:col-span-2 lg:col-span-5",
  },
  {
    title: "Shared Clipboard",
    text: "Copy text and images on your Mac and paste them on Android. Send selected phone text to your Mac, and look back through your clipboard history.",
    icon: Clipboard,
    visual: ClipboardVisual,
    className: "tone-sun lg:col-span-4",
  },
  {
    title: "File Transfer",
    text: "Transfer files in both directions. Transfers resume after connection interruptions, and received files are verified using SHA-256.",
    icon: FolderSync,
    visual: FilesVisual,
    className: "tone-lilac lg:col-span-4",
  },
  {
    title: "Screen Mirroring",
    text: "View your Android screen live on your Mac, with Smooth and Sharp quality options and up to 60 fps.",
    icon: ScreenShare,
    visual: MirrorVisual,
    className: "tone-ink lg:col-span-4",
  },
  {
    title: "Remote Control",
    text: "Use your Android phone from your Mac with a mouse and keyboard. Tap, swipe, scroll and type.",
    note: "Starts over USB with USB debugging on, then works without the cable.",
    icon: MousePointerClick,
    visual: RemoteVisual,
    className: "tone-lilac lg:col-span-5",
  },
  {
    title: "Desktop Mode",
    text: "Experience a separate resizable desktop for your phone on your Mac. Samsung DeX integration is supported on Samsung Galaxy phones.",
    note: "Starts the same way as remote control.",
    icon: Monitor,
    visual: DesktopVisual,
    className: "tone-coral lg:col-span-7",
  },
  {
    title: "Find My Phone",
    text: "Ring your phone at full alarm volume, even when silent or vibrating.",
    icon: BellRing,
    visual: FindVisual,
    className: "tone-ink lg:col-span-6",
  },
  {
    title: "Phone Status",
    text: "Monitor battery level, charging status and mobile network information directly from your Mac.",
    icon: BatteryCharging,
    visual: StatusVisual,
    className: "tone-mint lg:col-span-6",
  },
]

function FeatureCard({
  title,
  text,
  note,
  icon: Icon,
  visual: Visual,
  className,
}: Feature) {
  const [ref, inView] = useInView<HTMLElement>(0.25)
  return (
    <Reveal className={cn("min-w-0 rounded-[34px]", className)}>
      <article
        ref={ref}
        data-play={inView}
        className="flex h-full flex-col overflow-hidden rounded-[34px]"
      >
        <div
          aria-hidden="true"
          className="relative flex h-[290px] shrink-0 flex-col justify-center overflow-hidden px-6"
        >
          <Visual />
        </div>
        <div className="p-6 pt-7 sm:p-8 sm:pt-7">
          <h3 className="flex items-center gap-2.5 font-heading text-[28px] leading-none font-extrabold tracking-[-0.025em]">
            <Icon className="size-6" strokeWidth={2.5} />
            {title}
          </h3>
          <p className="mt-3 max-w-[52ch] leading-relaxed text-pretty text-muted-foreground">
            {text}
          </p>
          {note && (
            <p className="mt-2 text-[15px] font-semibold text-pretty">{note}</p>
          )}
        </div>
      </article>
    </Reveal>
  )
}

export function Features() {
  return (
    <Section id="features" tone="white">
      <SectionHeading
        id="features"
        lines={["What you need from your phone.", "Now on your Mac."]}
      />
      <div className="mt-14 grid gap-4 sm:mt-16 md:grid-cols-2 lg:grid-cols-12 lg:gap-5">
        {FEATURES.map((feature) => (
          <FeatureCard key={feature.title} {...feature} />
        ))}
      </div>
    </Section>
  )
}
