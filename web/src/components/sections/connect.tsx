import type { ReactNode } from "react"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"

const LINK = {
  fill: "none",
  strokeWidth: 2,
  strokeLinecap: "round" as const,
  strokeDasharray: "2 10",
  className: "animate-flow",
}

function PhoneGlyph({ x, y }: { x: number; y: number }) {
  return (
    <g transform={`translate(${x} ${y})`}>
      <rect
        width="44"
        height="84"
        rx="10"
        fill="#161228"
        stroke="#eeeaff"
        strokeOpacity="0.75"
        strokeWidth="2"
      />
      <path
        d="M17 75h10"
        stroke="#eeeaff"
        strokeOpacity="0.75"
        strokeWidth="2"
        strokeLinecap="round"
      />
    </g>
  )
}

function MacGlyph({ x, y }: { x: number; y: number }) {
  return (
    <g
      transform={`translate(${x} ${y})`}
      stroke="#eeeaff"
      strokeOpacity="0.75"
      strokeWidth="2"
    >
      <rect x="10" width="92" height="60" rx="7" fill="#161228" />
      <path d="M0 68h112" strokeWidth="5" strokeLinecap="round" />
    </g>
  )
}

function Diagram({ label, children }: { label: string; children: ReactNode }) {
  return (
    <svg viewBox="0 0 340 200" role="img" aria-label={label} className="w-full">
      {children}
    </svg>
  )
}

const WAYS = [
  {
    title: "Same Wi-Fi",
    text: "Connect your Mac and Android phone to the same Wi-Fi network. Tellora discovers and reconnects to your devices automatically.",
    diagram: (
      <Diagram label="A phone and a Mac both connected to one Wi-Fi router">
        <path d="M62 104 C 70 48, 110 38, 148 38" stroke="#8b5cff" {...LINK} />
        <path
          d="M192 38 C 230 38, 262 54, 264 110"
          stroke="#8b5cff"
          {...LINK}
        />
        <g stroke="#bba3ff" strokeWidth="2.5" strokeLinecap="round" fill="none">
          <path d="M156 32a20 20 0 0 1 28 0" />
          <path d="M162 40a11 11 0 0 1 16 0" />
        </g>
        <circle cx="170" cy="48" r="3" fill="#bba3ff" />
        <PhoneGlyph x={34} y={100} />
        <MacGlyph x={206} y={112} />
      </Diagram>
    ),
  },
  {
    title: "Phone Hotspot",
    text: "Connect your Mac to your Android phone's hotspot. Works with mobile data turned off. File transfers remain local and do not consume mobile data.",
    diagram: (
      <Diagram label="A phone broadcasting its own hotspot directly to a Mac">
        <g stroke="#ffc53d" strokeWidth="2.5" strokeLinecap="round" fill="none">
          <path d="M94 74a34 34 0 0 1 0 52" />
          <path d="M112 58a56 56 0 0 1 0 84" strokeOpacity="0.65" />
          <path d="M130 42a78 78 0 0 1 0 116" strokeOpacity="0.35" />
        </g>
        <PhoneGlyph x={34} y={58} />
        <MacGlyph x={206} y={70} />
      </Diagram>
    ),
  },
  {
    title: "USB Cable",
    text: "Connect your phone using a USB cable with USB debugging enabled. Tellora automatically uses the cable and returns to Wi-Fi when unplugged.",
    diagram: (
      <Diagram label="A phone plugged into a Mac with a USB cable">
        <path
          d="M56 128 C 56 192, 150 190, 170 150 S 214 118, 226 118"
          fill="none"
          stroke="#3ddc97"
          strokeWidth="4"
          strokeLinecap="round"
        />
        <PhoneGlyph x={34} y={28} />
        <rect x="50" y="112" width="12" height="17" rx="3" fill="#3ddc97" />
        <MacGlyph x={216} y={60} />
        <rect x="203" y="112" width="19" height="12" rx="3" fill="#3ddc97" />
      </Diagram>
    ),
  },
]

export function Connect() {
  return (
    <Section id="how-it-works" className="border-t border-line bg-ink-2">
      <SectionHeading id="how-it-works" title="Connected your way.">
        Tellora links your two devices directly. Pick whichever connection you
        have.
      </SectionHeading>
      <div className="mt-14 grid gap-4 sm:mt-16 lg:grid-cols-3">
        {WAYS.map((way, i) => (
          <Reveal key={way.title} delay={i * 0.08}>
            <article className="grid h-full overflow-hidden rounded-[22px] border border-line bg-ink transition-colors duration-300 hover:border-white/25 max-lg:sm:grid-cols-2 max-lg:sm:items-center lg:grid-rows-[auto_1fr]">
              <div className="mx-auto w-full max-w-[380px] px-6 pt-8 max-lg:sm:py-8">
                {way.diagram}
              </div>
              <div className="p-6 sm:p-8">
                <h3 className="text-2xl font-semibold tracking-[-0.025em]">
                  {way.title}
                </h3>
                <p className="mt-3 leading-relaxed text-pretty text-muted-foreground">
                  {way.text}
                </p>
              </div>
            </article>
          </Reveal>
        ))}
      </div>
    </Section>
  )
}
