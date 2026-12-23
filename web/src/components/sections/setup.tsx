import type { ReactNode } from "react"
import { Check, ShieldAlert } from "lucide-react"
import { SampleQr } from "@/components/mockups/atoms"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"

const PERMISSIONS = [
  "Nearby devices",
  "Notifications",
  "Notification access",
  "Phone, call log and contacts",
  "Unrestricted battery use",
]

function Strong({ children }: { children: ReactNode }) {
  return <strong className="font-medium text-foreground">{children}</strong>
}

function OpenAnyway() {
  return (
    <div className="w-full max-w-[340px] rounded-[16px] border border-white/14 bg-[#1b162a] p-5">
      <p className="text-sm font-semibold">Privacy & Security</p>
      <div className="mt-4 flex gap-3 rounded-[12px] bg-white/[0.055] p-3.5">
        <ShieldAlert className="size-5 shrink-0 text-amber" />
        <div>
          <p className="text-[13px] leading-snug">
            “Tellora” was blocked to protect your Mac.
          </p>
          <span className="mt-3 inline-block rounded-[7px] bg-primary px-3 py-1.5 text-xs font-medium text-white">
            Open Anyway
          </span>
        </div>
      </div>
    </div>
  )
}

function Permissions() {
  return (
    <div className="w-full max-w-[300px] rounded-[26px] border border-white/18 bg-[#1b162a] p-5">
      <p className="font-semibold">Finish setting up</p>
      <ul className="mt-3 grid gap-3">
        {PERMISSIONS.map((name, i) => (
          <li
            key={name}
            className="flex items-center justify-between gap-3 text-[13px]"
          >
            {name}
            {i < 4 ? (
              <Check className="size-4 shrink-0 text-green" />
            ) : (
              <span className="shrink-0 rounded-full bg-primary px-3 py-1 text-xs font-medium text-white">
                Allow
              </span>
            )}
          </li>
        ))}
      </ul>
    </div>
  )
}

function Scan() {
  return (
    <div className="relative">
      <SampleQr className="size-48" />
      <div className="absolute -inset-3 rounded-[22px] border-2 border-violet [mask:conic-gradient(#000_0_0)_top_left/36px_36px_no-repeat,conic-gradient(#000_0_0)_top_right/36px_36px_no-repeat,conic-gradient(#000_0_0)_bottom_left/36px_36px_no-repeat,conic-gradient(#000_0_0)_bottom_right/36px_36px_no-repeat]" />
      <div className="absolute inset-x-0 top-1 h-0.5 animate-scan rounded-full bg-violet shadow-[0_0_16px_3px_rgb(139_92_255/0.7)] [--scan:184px]" />
    </div>
  )
}

const STEPS = [
  {
    title: "Install on Mac",
    visual: <OpenAnyway />,
    body: (
      <>
        Download and unzip Tellora, then move <Strong>Tellora.app</Strong> to
        Applications. If macOS blocks it the first time, open{" "}
        <Strong>System Settings → Privacy & Security</Strong> and click{" "}
        <Strong>Open Anyway</Strong>.
      </>
    ),
  },
  {
    title: "Install on Android",
    visual: <Permissions />,
    body: (
      <>
        Open the APK and allow installation from the source you used. Then open
        Tellora and tap <Strong>Allow</Strong> on each line: Nearby Devices,
        Notifications, Notification Access, Phone, Call Log and Contacts, and
        unrestricted battery usage.
      </>
    ),
  },
  {
    title: "Pair your devices",
    visual: <Scan />,
    body: (
      <>
        On the Mac, go to <Strong>Devices → Pair Phone</Strong>. On the phone,
        tap <Strong>Pair with PC or Mac</Strong> and scan the QR code. From then
        on, they reconnect automatically.
      </>
    ),
  },
]

export function Setup() {
  return (
    <Section id="setup" className="border-t border-line bg-ink-2">
      <SectionHeading id="setup" title="Up and running in minutes." />
      <ol className="mt-14 grid gap-14 sm:mt-16 lg:grid-cols-3 lg:gap-8">
        {STEPS.map((step, i) => (
          <li key={step.title}>
            <Reveal delay={i * 0.08}>
              <div
                aria-hidden="true"
                className="grid h-[300px] place-items-center rounded-[22px] bg-ink px-5"
              >
                {step.visual}
              </div>
              <h3 className="mt-7 flex items-baseline gap-3 text-2xl font-semibold tracking-[-0.025em]">
                <span className="text-violet-soft tabular-nums">{i + 1}</span>
                {step.title}
              </h3>
              <p className="mt-3 leading-relaxed text-pretty text-muted-foreground">
                {step.body}
              </p>
            </Reveal>
          </li>
        ))}
      </ol>
    </Section>
  )
}
