import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type ComponentType,
} from "react"
import { gsap } from "gsap"
import { MacBuddy, PhoneBuddy, type Mood } from "@/components/buddies/buddies"
import {
  CallThing,
  CodeThing,
  FileThing,
  MessageThing,
  PasteThing,
  PhotoThing,
} from "@/components/buddies/objects"
import { useInView } from "@/hooks/use-in-view"
import { useReducedMotion } from "@/hooks/use-media-query"
import { glance } from "@/lib/gaze"
import { cn } from "@/lib/utils"

type Side = "phone" | "mac"

type Parcel = {
  id: string
  from: Side
  thing: ComponentType
  title: string
  text: string
}

/** What gets thrown. Only things Tellora really sends, in that direction. */
const PARCELS: Parcel[] = [
  {
    id: "message",
    from: "phone",
    thing: MessageThing,
    title: "Priya",
    text: "Are we still on for 7?",
  },
  {
    id: "code",
    from: "phone",
    thing: CodeThing,
    title: "Verification code",
    text: "482913 · Copy Code",
  },
  {
    id: "paste",
    from: "mac",
    thing: PasteThing,
    title: "Clipboard",
    text: "Ready to paste",
  },
  {
    id: "call",
    from: "phone",
    thing: CallThing,
    title: "Mom",
    text: "Incoming call",
  },
  {
    id: "file",
    from: "mac",
    thing: FileThing,
    title: "Trip-to-Hampi",
    text: "File received",
  },
  {
    id: "photo",
    from: "phone",
    thing: PhotoThing,
    title: "Photo",
    text: "In Downloads",
  },
]

const FLIGHT = 1.15

function Toast({ parcel, side }: { parcel: Parcel; side: Side }) {
  return (
    <span
      className={cn(
        "pointer-events-none absolute animate-card-in rounded-[0.9em] bg-white text-left leading-tight text-ink",
        side === "mac"
          ? "top-[9%] right-[13%] px-[1em] py-[0.7em] text-[clamp(10px,1.15vw,15px)]"
          : "inset-x-[11%] top-[55%] px-[0.8em] py-[0.6em] text-[clamp(9px,0.95vw,13px)]"
      )}
    >
      <span className="block truncate font-bold">{parcel.title}</span>
      <span className="block truncate opacity-75">{parcel.text}</span>
    </span>
  )
}

/** The phone and the Mac throw things to each other. Press one to throw. */
export function HeroScene() {
  const [stage, inView] = useInView<HTMLDivElement>(0.2)
  const reduced = useReducedMotion()
  const phone = useRef<HTMLButtonElement>(null)
  const mac = useRef<HTMLButtonElement>(null)
  const things = useRef<Record<string, HTMLSpanElement | null>>({})
  const flying = useRef(new Set<string>())
  const next = useRef(0)
  const [arrived, setArrived] = useState<Partial<Record<Side, Parcel>>>({})
  const [moods, setMoods] = useState<Record<Side, Mood>>({
    phone: "awake",
    mac: "awake",
  })

  const receive = useCallback((parcel: Parcel) => {
    const side: Side = parcel.from === "phone" ? "mac" : "phone"
    setArrived((all) => ({ ...all, [side]: parcel }))
    setMoods((all) => ({ ...all, [side]: "happy" }))
  }, [])

  // A happy face settles, and the toast goes away.
  useEffect(() => {
    if (moods.mac !== "happy" && moods.phone !== "happy") return
    const timer = setTimeout(
      () => setMoods({ phone: "awake", mac: "awake" }),
      1300
    )
    return () => clearTimeout(timer)
  }, [moods, arrived])
  useEffect(() => {
    if (!arrived.phone) return
    const timer = setTimeout(
      () => setArrived((all) => ({ ...all, phone: undefined })),
      2600
    )
    return () => clearTimeout(timer)
  }, [arrived.phone])

  const send = useCallback(
    (from?: Side) => {
      const box = stage.current?.getBoundingClientRect()
      if (!box || !phone.current || !mac.current) return
      const order = PARCELS.map(
        (_, i) => PARCELS[(next.current + i) % PARCELS.length]
      )
      const parcel = order.find(
        (p) => (!from || p.from === from) && !flying.current.has(p.id)
      )
      const el = parcel && things.current[parcel.id]
      if (!parcel || !el) return
      next.current = PARCELS.indexOf(parcel) + 1

      if (reduced) return receive(parcel)

      const pair =
        parcel.from === "phone"
          ? [phone.current, mac.current]
          : [mac.current, phone.current]
      const [start, end] = pair.map((node) => {
        const r = node.getBoundingClientRect()
        return {
          x: r.left + r.width / 2 - box.left,
          y: r.top + Math.min(r.height * 0.36, 130) - box.top,
        }
      })
      const peak = Math.min(start.y, end.y) - Math.min(box.height * 0.3, 78)
      const spin = start.x < end.x ? 1 : -1
      const size = Math.min(1, box.width / 1000 + 0.25)

      flying.current.add(parcel.id)
      gsap
        .timeline({
          onUpdate: () => {
            const r = el.getBoundingClientRect()
            glance(r.left + r.width / 2, r.top + r.height / 2)
          },
          onComplete: () => {
            flying.current.delete(parcel.id)
          },
        })
        .set(el, {
          x: start.x,
          y: start.y,
          xPercent: -50,
          yPercent: -50,
          scale: 0.2 * size,
          rotation: -26 * spin,
          autoAlpha: 1,
        })
        .fromTo(
          pair[0],
          { scaleX: 1.07, scaleY: 0.9 },
          { scaleX: 1, scaleY: 1, duration: 0.9, ease: "elastic.out(1, 0.4)" },
          0
        )
        .to(el, { scale: size, duration: 0.35, ease: "back.out(2)" }, 0)
        .to(el, { x: end.x, duration: FLIGHT, ease: "none" }, 0)
        .to(el, { rotation: 18 * spin, duration: FLIGHT, ease: "none" }, 0)
        .to(el, { y: peak, duration: FLIGHT / 2, ease: "power2.out" }, 0)
        .to(
          el,
          { y: end.y, duration: FLIGHT / 2, ease: "power2.in" },
          FLIGHT / 2
        )
        .to(
          el,
          { scale: 0.15 * size, autoAlpha: 0, duration: 0.16 },
          FLIGHT - 0.12
        )
        .add(() => receive(parcel), FLIGHT - 0.04)
        .fromTo(
          pair[1],
          { scaleX: 1.05, scaleY: 0.93 },
          { scaleX: 1, scaleY: 1, duration: 1, ease: "elastic.out(1, 0.4)" },
          FLIGHT - 0.04
        )
    },
    [stage, reduced, receive]
  )

  // They pop up from behind the next panel.
  useLayoutEffect(() => {
    if (reduced) return
    const ctx = gsap.context(() => {
      gsap.from("[data-pop]", {
        yPercent: 110,
        duration: 1.1,
        delay: 0.45,
        stagger: 0.14,
        ease: "back.out(1.5)",
      })
    }, stage)
    return () => ctx.revert()
  }, [stage, reduced])

  useEffect(() => {
    if (!inView || reduced) return
    const first = setTimeout(() => send(), 1700)
    const timer = setInterval(() => {
      if (!document.hidden) send()
    }, 2900)
    return () => {
      clearTimeout(first)
      clearInterval(timer)
    }
  }, [inView, reduced, send])

  // Stop anything still in the air when the scene goes away.
  useEffect(() => {
    const all = things.current
    return () => gsap.killTweensOf(Object.values(all))
  }, [])

  return (
    <div
      ref={stage}
      className="relative mx-auto mt-auto h-[clamp(250px,36vw,430px)] w-full max-w-[1300px]"
    >
      {/* The phone peeks over the next panel. */}
      <div className="absolute bottom-[calc(var(--panel-r)-5vw)] left-[4%] w-[27%] max-w-[218px] -rotate-[7deg] sm:left-[9%] sm:w-[17%] xl:bottom-2">
        <div data-pop>
          <button
            ref={phone}
            type="button"
            onClick={() => send("phone")}
            aria-label="Send something from the phone to the Mac"
            className="relative block w-full origin-bottom cursor-pointer rounded-[2.5rem] focus-ring"
          >
            <PhoneBuddy mood={moods.phone} className="w-full" />
            {arrived.phone && (
              <Toast
                key={arrived.phone.id}
                parcel={arrived.phone}
                side="phone"
              />
            )}
          </button>
        </div>
      </div>
      {/* The Mac sits on its edge. */}
      <div className="absolute right-[3%] bottom-(--panel-r) w-[61%] max-w-[560px] sm:right-[7%] sm:w-[45%]">
        <div data-pop>
          <button
            ref={mac}
            type="button"
            onClick={() => send("mac")}
            aria-label="Send something from the Mac to the phone"
            className="relative block w-full origin-bottom cursor-pointer rounded-2xl focus-ring"
          >
            <MacBuddy mood={moods.mac} className="w-full" />
            {arrived.mac && (
              <Toast key={arrived.mac.id} parcel={arrived.mac} side="mac" />
            )}
          </button>
        </div>
      </div>
      <div aria-hidden="true" className="pointer-events-none">
        {PARCELS.map(({ id, thing: ThingShape }) => (
          <span
            key={id}
            ref={(el) => {
              things.current[id] = el
            }}
            className="invisible absolute top-0 left-0 will-change-transform"
          >
            <ThingShape />
          </span>
        ))}
      </div>
    </div>
  )
}
