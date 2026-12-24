import { useCallback, useEffect, useRef } from "react"
import { gsap } from "gsap"
import { FaceBadge } from "@/components/buddies/buddies"
import { GitHubIcon } from "@/components/site/icons"
import { LinkButton } from "@/components/site/link-button"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { useInView } from "@/hooks/use-in-view"
import { useReducedMotion } from "@/hooks/use-media-query"
import { site } from "@/site.config"

const { author } = site

/** A name badge on a lanyard. It drops in swinging, and swings when nudged. */
function Badge() {
  const [ref, seen] = useInView<HTMLDivElement>(0.3, true)
  const badge = useRef<HTMLDivElement>(null)
  const reduced = useReducedMotion()

  const swing = useCallback(
    (from: number) => {
      if (reduced) return
      gsap.fromTo(
        badge.current,
        { rotation: from },
        {
          rotation: 0,
          duration: 3,
          ease: "elastic.out(1.1, 0.22)",
          overwrite: true,
        }
      )
    },
    [reduced]
  )

  useEffect(() => {
    if (seen) swing(16)
  }, [seen, swing])
  useEffect(() => {
    const el = badge.current
    return () => gsap.killTweensOf(el)
  }, [])

  return (
    <div
      ref={ref}
      className="mx-auto w-full max-w-[330px] max-lg:order-first max-lg:mt-10"
    >
      <div
        ref={badge}
        onPointerEnter={(event) => {
          const box = event.currentTarget.getBoundingClientRect()
          // Pushed away from the side the pointer came in on.
          swing(event.clientX < box.left + box.width / 2 ? -9 : 9)
        }}
        className="relative origin-[50%_-190px]"
      >
        {/* The lanyard runs up behind the panel before this one. */}
        <svg
          viewBox="0 0 120 420"
          aria-hidden="true"
          className="pointer-events-none absolute bottom-[calc(100%-34px)] left-1/2 h-[420px] w-[120px] -translate-x-1/2"
        >
          <path d="M8 0l46 392" stroke="#5b2ce6" strokeWidth="18" />
          <path d="M112 0L66 392" stroke="#7d5af0" strokeWidth="18" />
          <rect x="42" y="372" width="36" height="42" rx="10" fill="#1c0f3f" />
        </svg>
        <div className="tone-white relative overflow-hidden rounded-[34px] text-center shadow-[0_30px_60px_-28px_rgb(28_15_63/0.6)]">
          <div className="tone-mint px-6 pt-5 pb-8">
            <span className="mx-auto block h-3.5 w-20 rounded-full bg-ink" />
            <FaceBadge className="mx-auto mt-6 w-[148px]" />
          </div>
          <div className="px-6 pt-6 pb-7">
            <h3 className="font-heading text-[32px] leading-none font-extrabold tracking-[-0.025em] text-balance">
              {author.name}
            </h3>
            <p className="mt-2 text-lg text-muted-foreground">
              Maker of {site.name}
            </p>
            <ul className="mt-5 flex justify-center gap-1.5 text-[15px] font-semibold">
              <li className="rounded-full bg-sun px-3 py-1">Mac</li>
              <li className="rounded-full bg-mint px-3 py-1">Android</li>
              <li className="rounded-full bg-lilac px-3 py-1">Windows</li>
            </ul>
          </div>
        </div>
      </div>
    </div>
  )
}

export function Author() {
  return (
    <Section id="author" tone="coral" className="overflow-clip">
      <div className="grid items-center gap-x-16 gap-y-14 lg:grid-cols-[7fr_5fr]">
        <div>
          <SectionHeading id="author" lines={["Meet the", "maker."]}>
            {author.name} makes {site.name} for Mac, Android and Windows. It's
            open source under the MIT license, so you can read every line.
          </SectionHeading>
          <Reveal delay={0.2} className="mt-8 flex flex-wrap gap-3">
            <LinkButton href={author.github} target="_blank" rel="noreferrer">
              <GitHubIcon className="size-5" />
              Follow on GitHub
            </LinkButton>
            <LinkButton
              href={site.github}
              target="_blank"
              rel="noreferrer"
              variant="outline"
            >
              Read the code
            </LinkButton>
          </Reveal>
        </div>
        <Badge />
      </div>
    </Section>
  )
}
