import { useLayoutEffect, useRef } from "react"
import { gsap } from "gsap"
import { ScrollTrigger } from "gsap/ScrollTrigger"
import { PhoneBuddy } from "@/components/buddies/buddies"
import { TelloraWindow } from "@/components/demo/tellora-window"
import { Section, SectionHeading } from "@/components/site/section"
import { useReducedMotion } from "@/hooks/use-media-query"

gsap.registerPlugin(ScrollTrigger)

export function Demo() {
  const scene = useRef<HTMLDivElement>(null)
  const reduced = useReducedMotion()

  // The window tips upright as it scrolls in, and the phone climbs up behind it.
  useLayoutEffect(() => {
    if (reduced) return
    const ctx = gsap.context(() => {
      const scrollTrigger = {
        trigger: scene.current,
        start: "top 95%",
        end: "top 25%",
        scrub: 0.6,
      }
      gsap.from("[data-window]", {
        rotationX: 24,
        scale: 0.9,
        transformPerspective: 1400,
        transformOrigin: "50% 100%",
        ease: "none",
        scrollTrigger,
      })
      gsap.from("[data-climb]", {
        yPercent: 62,
        rotation: -4,
        ease: "none",
        scrollTrigger: { ...scrollTrigger, start: "top 60%", end: "top 12%" },
      })
    }, scene)
    return () => ctx.revert()
  }, [reduced])

  return (
    <Section id="demo" tone="lilac">
      <SectionHeading
        id="demo"
        align="center"
        lines={["Your phone.", "Right where you need it."]}
      >
        This is what Tellora looks like on your Mac. Answer the call, reply to
        Priya, copy the code.
      </SectionHeading>
      <div
        ref={scene}
        className="relative mx-auto mt-28 max-w-[1060px] sm:mt-36"
      >
        <div
          data-climb
          className="absolute -top-[92px] right-[8%] w-[124px] sm:-top-[128px] sm:w-[168px]"
        >
          <PhoneBuddy className="w-full rotate-[8deg]" />
        </div>
        <div data-window className="relative">
          <TelloraWindow
            initialSection="Notifications"
            className="h-[660px] rounded-[22px]! shadow-[0_40px_80px_-30px_rgb(28_15_63/0.6)]"
          />
        </div>
      </div>
      <p className="mt-6 text-center text-[15px] text-muted-foreground">
        An interactive demo with sample data. It isn't connected to a real
        phone.
      </p>
    </Section>
  )
}
