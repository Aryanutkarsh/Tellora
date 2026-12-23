import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"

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

export function Performance() {
  return (
    <Section id="performance" className="border-t border-line bg-ink-2">
      <SectionHeading id="performance" title="Built for real-world use.">
        Measured on a real phone and a real Mac.
      </SectionHeading>
      <div className="mt-14 grid gap-x-20 gap-y-16 sm:mt-20 lg:grid-cols-[7fr_5fr]">
        <Reveal>
          <h3 className="text-xl font-semibold tracking-[-0.02em]">
            File transfer
          </h3>
          <ul className="mt-2">
            {TRANSFERS.map((t) => (
              <li key={t.name} className="border-b border-line py-7">
                <div className="flex items-end justify-between gap-4">
                  <div>
                    <p className="text-lg">{t.name}</p>
                    {t.rate && (
                      <p className="mt-0.5 font-mono text-sm text-muted-foreground">
                        {t.rate}
                      </p>
                    )}
                  </div>
                  <p className="text-[clamp(2.75rem,7vw,5rem)] leading-[0.85] font-semibold tracking-[-0.05em] tabular-nums">
                    {t.seconds}
                    <span className="ml-1.5 text-[0.36em] font-medium tracking-normal text-muted-foreground">
                      seconds
                    </span>
                  </p>
                </div>
                <div
                  className="mt-6 h-1 rounded-full bg-violet"
                  style={{ width: `${(t.seconds / LONGEST) * 100}%` }}
                />
              </li>
            ))}
          </ul>
        </Reveal>
        <div className="grid content-start gap-16">
          <Reveal>
            <h3 className="text-xl font-semibold tracking-[-0.02em]">
              Remote control
            </h3>
            <p className="mt-6 text-[clamp(4.5rem,11vw,8rem)] leading-[0.85] font-semibold tracking-[-0.06em] text-amber tabular-nums">
              ~60
              <span className="ml-2 text-[0.3em] font-medium tracking-normal">
                ms
              </span>
            </p>
            <p className="mt-6 text-pretty text-muted-foreground">
              Median latency, from 14 samples on version 2.1.0.
            </p>
          </Reveal>
          <Reveal>
            <h3 className="flex items-baseline justify-between text-xl font-semibold tracking-[-0.02em]">
              Screen mirroring
              <span className="text-base font-normal text-muted-foreground">
                up to 60 fps
              </span>
            </h3>
            <ul className="mt-6 flex items-end gap-4">
              {QUALITIES.map((q) => (
                <li
                  key={q.name}
                  className="flex aspect-[4/3] min-w-0 flex-col justify-end rounded-[14px] border border-violet/45 bg-violet/10 p-3.5 sm:p-4"
                  style={{ flexGrow: q.pixels, flexBasis: 0 }}
                >
                  <p className="font-semibold">{q.name}</p>
                  <p className="font-mono text-xs leading-5 text-muted-foreground">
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
      <p className="mt-14 max-w-3xl text-sm leading-relaxed text-pretty text-muted-foreground">
        <strong className="font-medium text-foreground">
          How we measured.
        </strong>{" "}
        File transfers ran over regular Wi-Fi between a Galaxy S24 and a
        MacBook. We haven't published speeds for the USB cable or the phone's
        hotspot because we haven't measured them. Your results depend on your
        network and devices.
      </p>
    </Section>
  )
}
