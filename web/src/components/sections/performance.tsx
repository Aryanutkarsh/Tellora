import { useRef, useState } from "react"
import { CountUp } from "@/components/site/count-up"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { useInView } from "@/hooks/use-in-view"
import { cn } from "@/lib/utils"

const TRANSFERS = [
  { name: "1 GB file", seconds: 94.6, rate: "about 10.8 MiB/s" },
  { name: "300 MiB file", seconds: 24.4, rate: "about 12.3 MiB/s" },
  { name: "50 small files", seconds: 7 },
]
const LONGEST = Math.max(...TRANSFERS.map((t) => t.seconds))

const QUALITIES = [
  { name: "Smooth", pixels: 1280, rate: 6 },
  { name: "Sharp", pixels: 1920, rate: 12 },
]

const LATENCY = 60

function Transfer({ name, seconds, rate }: (typeof TRANSFERS)[number]) {
  const [ref, seen] = useInView<HTMLLIElement>(0.5, true)
  const decimals = Number.isInteger(seconds) ? 0 : 1
  return (
    <li ref={ref} className="py-6">
      <div className="flex items-end justify-between gap-4">
        <div>
          <p className="text-xl font-bold">{name}</p>
          {rate && <p className="mt-0.5 text-muted-foreground">{rate}</p>}
        </div>
        <p className="display text-[clamp(3.5rem,8.5vw,6.5rem)] leading-[0.75]! tabular-nums">
          <CountUp value={seconds} decimals={decimals} />
          <span className="ml-2 font-sans text-lg font-semibold tracking-normal sm:text-xl">
            seconds
          </span>
        </p>
      </div>
      <div className="mt-6 h-7 rounded-full bg-white/45">
        <div
          className="h-full origin-left rounded-full bg-ink transition-transform duration-[1600ms] ease-[cubic-bezier(0.2,0.8,0.2,1)]"
          style={{
            width: `${(seconds / LONGEST) * 100}%`,
            transform: seen ? "none" : "scaleX(0)",
          }}
        />
      </div>
    </li>
  )
}

/** Press, and the second light follows after the measured delay. */
function FeelIt() {
  const [mac, setMac] = useState(false)
  const [phone, setPhone] = useState(false)
  const timers = useRef<number[]>([])
  const press = () => {
    timers.current.forEach(clearTimeout)
    setPhone(false)
    setMac(true)
    timers.current = [
      window.setTimeout(() => setPhone(true), LATENCY),
      window.setTimeout(() => setMac(false), 420),
      window.setTimeout(() => setPhone(false), 420 + LATENCY),
    ]
  }
  const light = (on: boolean) =>
    cn(
      "size-5 rounded-full border-[3px] border-ink",
      on ? "bg-sun" : "bg-white"
    )
  return (
    <div className="mt-6 flex flex-wrap items-center gap-x-6 gap-y-3">
      <button
        type="button"
        onClick={press}
        className="h-12 cursor-pointer rounded-full bg-ink px-6 font-semibold text-white focus-ring transition-[scale] duration-200 hover:scale-[1.04] active:scale-95 active:duration-0"
      >
        Feel {LATENCY} ms
      </button>
      <p className="flex items-center gap-2.5 font-semibold" aria-hidden="true">
        <span className={light(mac)} /> Mac
        <span className={cn("ml-3", light(phone))} /> Phone
      </p>
    </div>
  )
}

export function Performance() {
  return (
    <Section id="performance" tone="mint">
      <SectionHeading id="performance" lines={["Built for real-world use."]}>
        Measured on a real phone and a real Mac.
      </SectionHeading>
      <div className="mt-14 grid gap-x-20 gap-y-16 sm:mt-16 lg:grid-cols-[7fr_5fr]">
        <div>
          <h3 className="font-heading text-[28px] font-extrabold tracking-[-0.025em]">
            File transfer
          </h3>
          <ul className="mt-1">
            {TRANSFERS.map((t) => (
              <Transfer key={t.name} {...t} />
            ))}
          </ul>
        </div>
        <div className="grid content-start gap-14">
          <Reveal>
            <h3 className="font-heading text-[28px] font-extrabold tracking-[-0.025em]">
              Remote control
            </h3>
            <p className="mt-6 display text-[clamp(6rem,14vw,10.5rem)] leading-[0.72]! tabular-nums">
              ~{LATENCY}
              <span className="ml-2 text-[0.3em]">ms</span>
            </p>
            <p className="mt-6 text-pretty text-muted-foreground">
              Median latency, from 14 samples on version 2.1.0.
            </p>
            <FeelIt />
          </Reveal>
          <Reveal>
            <h3 className="flex flex-wrap items-baseline justify-between gap-x-4 font-heading text-[28px] font-extrabold tracking-[-0.025em]">
              Screen mirroring
              <span className="font-sans text-base font-medium tracking-normal text-muted-foreground">
                up to 60 fps
              </span>
            </h3>
            <ul className="mt-5 flex items-end gap-3">
              {QUALITIES.map((q, i) => (
                <li
                  key={q.name}
                  className={cn(
                    "flex aspect-[4/3] min-w-0 flex-col justify-end rounded-[22px] p-3.5 sm:p-4",
                    i ? "tone-ink" : "tone-white"
                  )}
                  style={{ flexGrow: q.pixels, flexBasis: 0 }}
                >
                  <p className="text-lg font-bold">{q.name}</p>
                  <p className="text-[15px] leading-5 text-muted-foreground">
                    {q.pixels} px
                    <br />
                    {q.rate} Mbit/s
                  </p>
                </li>
              ))}
            </ul>
          </Reveal>
        </div>
      </div>
      <p className="mt-14 max-w-3xl text-[15px] leading-relaxed text-pretty text-muted-foreground">
        <strong className="font-bold text-foreground">How we measured.</strong>{" "}
        File transfers ran over regular Wi-Fi between a Galaxy S24 and a
        MacBook. We haven't published speeds for the USB cable or the phone's
        hotspot because we haven't measured them. Your results depend on your
        network and devices.
      </p>
    </Section>
  )
}
