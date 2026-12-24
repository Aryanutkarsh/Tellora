import type { ReactNode } from "react"
import { Check, MousePointer2, ShieldAlert } from "lucide-react"
import { SampleQr } from "@/components/mockups/atoms"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { useInView } from "@/hooks/use-in-view"
import { cn } from "@/lib/utils"

const PERMISSIONS = [
  "Nearby devices",
  "Notifications",
  "Notification access",
  "Phone, call log and contacts",
  "Unrestricted battery use",
]

function Strong({ children }: { children: ReactNode }) {
  return <strong className="font-bold text-foreground">{children}</strong>
}

function OpenAnyway() {
  return (
    <div className="app-ui relative w-full max-w-[340px] rounded-[16px] border border-white/14 bg-[#1b162a] p-5">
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
      <MousePointer2
        className="absolute top-[118px] left-[122px] size-9 fill-white text-ink"
        strokeWidth={1.8}
        style={{ animation: "cursor-tour 5s ease-in-out infinite" }}
      />
    </div>
  )
}

function Permissions() {
  return (
    <div className="app-ui w-full max-w-[300px] rounded-[26px] border border-white/18 bg-[#1b162a] p-5">
      <p className="font-semibold">Finish setting up</p>
      <ul className="mt-3 grid gap-3">
        {PERMISSIONS.map((name, i) => (
          <li
            key={name}
            className="flex items-center justify-between gap-3 text-[13px]"
          >
            {name}
            {i < 4 ? (
              <Check
                className="size-5 shrink-0 text-green"
                strokeWidth={3}
                style={{
                  animation: `tick-on 6s ease-out ${i * 0.45}s infinite both`,
                }}
              />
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
      <div className="absolute -inset-3 rounded-[22px] border-[5px] border-ink [mask:conic-gradient(#000_0_0)_top_left/36px_36px_no-repeat,conic-gradient(#000_0_0)_top_right/36px_36px_no-repeat,conic-gradient(#000_0_0)_bottom_left/36px_36px_no-repeat,conic-gradient(#000_0_0)_bottom_right/36px_36px_no-repeat]" />
      <div className="absolute inset-x-0 top-1 h-1.5 animate-scan rounded-full bg-coral [--scan:184px]" />
    </div>
  )
}

const STEPS = [
  {
    title: "Install on Mac",
    tone: "tone-sun",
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
    tone: "tone-mint",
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
    tone: "tone-coral",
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
  const [ref, inView] = useInView<HTMLOListElement>(0.1)
  return (
    <Section id="setup" tone="white">
      <SectionHeading id="setup" lines={["Up and running", "in minutes."]} />
      <ol
        ref={ref}
        data-play={inView}
        className="mt-14 grid gap-12 sm:mt-16 lg:grid-cols-3 lg:gap-5"
      >
        {STEPS.map((step, i) => (
          <li key={step.title}>
            <Reveal delay={i * 0.1}>
              <div
                aria-hidden="true"
                className={cn(
                  "grid h-[320px] place-items-center rounded-[34px] px-5",
                  step.tone
                )}
              >
                {step.visual}
              </div>
              <h3 className="mt-6 flex items-center gap-3 font-heading text-[28px] leading-none font-extrabold tracking-[-0.025em]">
                <span
                  className={cn(
                    "grid size-10 shrink-0 place-items-center rounded-full text-xl",
                    step.tone
                  )}
                >
                  {i + 1}
                </span>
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
