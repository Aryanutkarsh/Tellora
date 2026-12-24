import { useEffect, useState, type CSSProperties } from "react"
import { Cable, Radio, Wifi, type LucideIcon } from "lucide-react"
import { MacBuddy, PhoneBuddy } from "@/components/buddies/buddies"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { useInView } from "@/hooks/use-in-view"
import { useReducedMotion } from "@/hooks/use-media-query"
import { cn } from "@/lib/utils"

type Way = "wifi" | "hotspot" | "usb"

const WAYS: { id: Way; title: string; text: string; icon: LucideIcon }[] = [
  {
    id: "wifi",
    title: "Same Wi-Fi",
    text: "Connect your Mac and Android phone to the same Wi-Fi network. Tellora discovers and reconnects to your devices automatically.",
    icon: Wifi,
  },
  {
    id: "hotspot",
    title: "Phone Hotspot",
    text: "Connect your Mac to your Android phone's hotspot. Works with mobile data turned off. File transfers remain local and do not consume mobile data.",
    icon: Radio,
  },
  {
    id: "usb",
    title: "USB Cable",
    text: "Connect your phone using a USB cable with USB debugging enabled. Tellora automatically uses the cable and returns to Wi-Fi when unplugged.",
    icon: Cable,
  },
]

const LABELS: Record<Way, string> = {
  wifi: "The phone and the Mac both connected to one Wi-Fi router",
  hotspot: "The phone broadcasting its own hotspot straight to the Mac",
  usb: "The phone plugged into the Mac with a USB cable",
}

/** The line each connection's packets travel, in the stage's own units. */
const PATHS: Record<Way, string> = {
  wifi: "M150 130 C 190 62, 270 62, 340 84 C 410 62, 480 70, 530 170",
  hotspot: "M170 196 H 480",
  usb: "M110 340 C 110 408, 210 412, 256 376 S 300 348, 338 348",
}

function Packets({ way }: { way: Way }) {
  return [0, 0.8, 1.6].map((delay, i) => (
    <circle
      key={`${way}-${delay}`}
      r="9"
      fill={["#4fe0a5", "#ffcb3d", "#ff7a66"][i]}
      style={
        {
          offsetPath: `path("${PATHS[way]}")`,
          animation: `packet 2.4s cubic-bezier(0.5, 0.1, 0.5, 0.9) ${delay}s infinite both`,
        } as CSSProperties
      }
    />
  ))
}

function Stage({ way }: { way: Way }) {
  const layer = (id: Way) =>
    cn(
      "[transform-origin:center] transition-[opacity,transform] duration-500 ease-[cubic-bezier(0.3,1.5,0.5,1)] [transform-box:fill-box]",
      way === id ? "opacity-100" : "scale-75 opacity-0"
    )
  return (
    <svg
      viewBox="0 0 700 420"
      role="img"
      aria-label={LABELS[way]}
      className="mx-auto block w-full max-w-[820px] text-white"
    >
      <g className={layer("wifi")}>
        <path
          d={PATHS.wifi}
          fill="none"
          stroke="#fff"
          strokeOpacity="0.45"
          strokeWidth="5"
          strokeLinecap="round"
          strokeDasharray="1 14"
        />
        <g transform="translate(340 92)">
          <g fill="none" stroke="#ffcb3d" strokeWidth="8" strokeLinecap="round">
            <path d="M-20 -46a28 28 0 0 1 40 0" />
            <path d="M-38 -64a54 54 0 0 1 76 0" />
          </g>
          <path
            d="M0 -4v-22"
            stroke="#fff"
            strokeWidth="8"
            strokeLinecap="round"
          />
          <rect x="-52" y="-6" width="104" height="34" rx="14" fill="#fff" />
          <circle cx="-28" cy="11" r="5" fill="#4fe0a5" />
          <circle cx="-10" cy="11" r="5" fill="#ff7a66" />
        </g>
      </g>
      <g
        className={layer("hotspot")}
        fill="none"
        stroke="#ffcb3d"
        strokeWidth="10"
        strokeLinecap="round"
      >
        <path d="M206 158a56 56 0 0 1 0 76" />
        <path d="M240 128a100 100 0 0 1 0 136" strokeOpacity="0.7" />
        <path d="M274 98a144 144 0 0 1 0 196" strokeOpacity="0.4" />
      </g>
      <g className={layer("usb")} strokeLinecap="round">
        <path d={PATHS.usb} fill="none" stroke="#fff" strokeWidth="12" />
      </g>
      <Packets way={way} />
      <svg x="34" y="66" width="152" height="283">
        <PhoneBuddy
          mood={way === "usb" ? "happy" : "awake"}
          className="size-full"
        />
      </svg>
      <svg x="326" y="138" width="352" height="220">
        <MacBuddy
          mood={way === "usb" ? "happy" : "awake"}
          className="size-full"
        />
      </svg>
    </svg>
  )
}

export function Connect() {
  const [way, setWay] = useState<Way>("wifi")
  const [picked, setPicked] = useState(false)
  const [ref, inView] = useInView<HTMLDivElement>(0.4)
  const reduced = useReducedMotion()

  // Shows each way in turn until the visitor picks one.
  useEffect(() => {
    if (!inView || picked || reduced) return
    const timer = setInterval(
      () =>
        setWay((now) => {
          const i = WAYS.findIndex((w) => w.id === now)
          return WAYS[(i + 1) % WAYS.length].id
        }),
      4200
    )
    return () => clearInterval(timer)
  }, [inView, picked, reduced])

  return (
    <Section id="how-it-works" tone="sun">
      <SectionHeading id="how-it-works" lines={["Connected your way."]}>
        Tellora links your two devices directly. Pick whichever connection you
        have.
      </SectionHeading>
      <Reveal className="mt-12 sm:mt-14">
        <div
          ref={ref}
          data-play={inView}
          className="tone-grape overflow-hidden rounded-[34px] px-4 pt-6 sm:px-10"
        >
          <Stage way={way} />
        </div>
        <div className="mt-4 grid gap-3 lg:grid-cols-3 lg:gap-4">
          {WAYS.map(({ id, title, text, icon: Icon }) => (
            <button
              key={id}
              type="button"
              aria-pressed={way === id}
              onClick={() => {
                setWay(id)
                setPicked(true)
              }}
              className={cn(
                "flex cursor-pointer flex-col items-start rounded-[28px] p-6 text-left focus-ring transition-[background-color,scale] duration-300 ease-out active:scale-[0.98]",
                way === id ? "bg-white" : "bg-white/35 hover:bg-white/60"
              )}
            >
              <span className="flex items-center gap-2.5 font-heading text-[26px] leading-none font-extrabold tracking-[-0.025em]">
                <Icon className="size-6" strokeWidth={2.5} />
                {title}
              </span>
              <span className="mt-3 leading-relaxed text-pretty text-muted-foreground">
                {text}
              </span>
            </button>
          ))}
        </div>
      </Reveal>
    </Section>
  )
}
