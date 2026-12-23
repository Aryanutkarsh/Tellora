import { useEffect, useState } from "react"
import { NOTIFICATIONS } from "@/components/demo/data"
import { TelloraWindow } from "@/components/demo/tellora-window"
import { AppIcon, MacBanner } from "@/components/mockups/atoms"
import { AndroidPhone, MacBook } from "@/components/mockups/devices"
import { Stage } from "@/components/mockups/stage"
import { useInView } from "@/hooks/use-in-view"
import { useMediaQuery, useReducedMotion } from "@/hooks/use-media-query"

/** Notifications in the order they arrive: a parcel, a code, then a message. */
const EVENTS = [NOTIFICATIONS[2], NOTIFICATIONS[1], NOTIFICATIONS[0]]
/** Each event takes two steps: it lands on the phone, then on the Mac. */
const LAST_STEP = EVENTS.length * 2

/** Plays once while on screen, then rests on the final state. */
function useArrivals(playing: boolean, skip: boolean) {
  const [step, setStep] = useState(0)

  useEffect(() => {
    if (!playing || step >= LAST_STEP) return
    const delay = step === 0 ? 900 : step % 2 ? 750 : 2000
    const timer = setTimeout(() => setStep((s) => s + 1), delay)
    return () => clearTimeout(timer)
  }, [playing, step])

  const now = skip ? LAST_STEP : step
  return { onPhone: Math.ceil(now / 2), onMac: Math.floor(now / 2) }
}

function Beam({
  path,
  width,
  height,
  className,
  pulse,
}: {
  path: string
  width: number
  height: number
  className: string
  pulse: number
}) {
  return (
    <svg
      width={width}
      height={height}
      viewBox={`0 0 ${width} ${height}`}
      fill="none"
      className={className}
    >
      <path
        d={path}
        stroke="#8b5cff"
        strokeOpacity="0.14"
        strokeWidth="14"
        strokeLinecap="round"
      />
      <path
        d={path}
        stroke="#8b5cff"
        strokeWidth="2"
        strokeLinecap="round"
        strokeDasharray="2 10"
        className="animate-flow"
      />
      {pulse > 0 && (
        <path
          key={pulse}
          d={path}
          pathLength={1}
          stroke="#d9ccff"
          strokeWidth="4"
          strokeLinecap="round"
          strokeDasharray="0.24 2"
          opacity="0"
          className="animate-pulse-along"
        />
      )}
    </svg>
  )
}

function PhoneScreen({ count }: { count: number }) {
  return (
    <AndroidPhone>
      <div className="mt-7 px-2 text-white">
        <p className="text-[52px] leading-none font-medium tracking-[-0.04em] tabular-nums">
          9:41
        </p>
        <p className="mt-1.5 text-[13px] text-white/75">Wed, 23 December</p>
      </div>
      <div className="mt-6 grid gap-2">
        {EVENTS.slice(0, count)
          .reverse()
          .map((event) => (
            <div
              key={event.id}
              className="flex animate-card-in gap-2.5 rounded-[20px] bg-[#3b2f66] p-3"
            >
              <AppIcon app={event.app} className="size-8 rounded-full" />
              <div className="min-w-0">
                <p className="text-[12.5px] font-semibold">{event.title}</p>
                <p className="line-clamp-2 text-[11.5px] leading-snug text-white/75">
                  {event.text}
                </p>
              </div>
            </div>
          ))}
      </div>
    </AndroidPhone>
  )
}

function MacScreen({
  count,
  bannerClass,
}: {
  count: number
  bannerClass: string
}) {
  const latest = EVENTS[count - 1]
  return (
    <MacBook>
      <TelloraWindow
        notifications={EVENTS.slice(0, count).reverse()}
        className="absolute top-[58px] left-[44px] h-[438px] w-[744px] shadow-[0_40px_80px_-20px_rgb(0_0_0/0.75)]"
      />
      {latest && (
        <MacBanner
          key={latest.id}
          app={latest.app}
          title={latest.title}
          text={latest.text}
          className={bannerClass}
          actions={
            (latest.code || latest.canReply) && (
              <span className="rounded-[8px] bg-white/14 px-2.5 py-1.5 text-xs font-medium whitespace-nowrap">
                {latest.code ? "Copy Code" : "Reply"}
              </span>
            )
          }
        />
      )}
    </MacBook>
  )
}

export function HeroScene() {
  const [ref, inView] = useInView<HTMLDivElement>(0.15)
  const wide = useMediaQuery("(min-width: 768px)")
  const { onPhone, onMac } = useArrivals(inView, useReducedMotion())

  return (
    <div
      ref={ref}
      role="img"
      aria-label="Notifications arrive on an Android phone and appear a moment later on a MacBook running Tellora, which shows a connected Galaxy S24 at 82% battery."
    >
      <div inert>
        {wide ? (
          <Stage width={1240} height={600}>
            <div className="absolute top-[86px] left-0">
              <PhoneScreen count={onPhone} />
            </div>
            <Beam
              width={170}
              height={170}
              path="M10 152 C 80 152, 88 18, 160 18"
              className="absolute top-[236px] left-[218px]"
              pulse={onPhone}
            />
            <div className="absolute top-0 left-[340px]">
              <MacScreen
                count={onMac}
                bannerClass="absolute top-10 right-3 w-[330px] animate-banner-in"
              />
            </div>
          </Stage>
        ) : (
          <Stage width={390} height={800}>
            <div className="absolute top-0 left-[6px] origin-top-left scale-[0.62]">
              <MacScreen
                count={onMac}
                bannerClass="absolute top-10 left-[190px] w-[350px] animate-banner-in"
              />
            </div>
            <Beam
              width={40}
              height={96}
              path="M20 88 V 8"
              className="absolute top-[352px] left-[175px]"
              pulse={onPhone}
            />
            <div className="absolute top-[440px] left-[52px] h-[360px] w-[286px] overflow-hidden [mask-image:linear-gradient(#000_80%,transparent)]">
              <div className="origin-top-left scale-[1.2]">
                <PhoneScreen count={onPhone} />
              </div>
            </div>
          </Stage>
        )}
      </div>
    </div>
  )
}
