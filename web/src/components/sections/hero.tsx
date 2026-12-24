import { Download } from "lucide-react"
import SplitText from "@/components/SplitText"
import { LinkButton } from "@/components/site/link-button"
import { Container } from "@/components/site/section"
import { HeroScene } from "./hero-scene"

const LINES = ["Your Android.", "Your Mac.", "Finally, together."]

export function Hero() {
  return (
    <section
      id="top"
      className="tone-grape relative flex min-h-[min(100svh,1040px)] flex-col overflow-x-clip pt-28 sm:pt-32"
    >
      <Container className="relative z-10 text-center">
        <h1 className="display text-[clamp(3.1rem,7vw,6.5rem)] leading-[0.94]! tracking-[-0.02em]!">
          <span className="sr-only">{LINES.join(" ")}</span>
          <span aria-hidden="true">
            {LINES.map((line, i) => (
              <span
                key={line}
                className={
                  i < 2 ? "block lg:mx-[0.11em] lg:inline-block" : "block"
                }
              >
                <SplitText
                  text={line}
                  tag="span"
                  splitType="chars"
                  effect="pop"
                  trigger="load"
                  delay={28}
                  duration={0.7 + i * 0.15}
                />
              </span>
            ))}
          </span>
        </h1>
        <p className="mx-auto mt-6 max-w-[39rem] text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
          Your phone's notifications, calls, clipboard, files and screen, right
          on your Mac. No cloud. No account. No internet needed.
        </p>
        <div className="mt-7 flex flex-col items-center justify-center gap-3 sm:flex-row">
          <LinkButton
            href="#downloads"
            variant="sun"
            className="max-sm:w-full max-sm:max-w-xs"
          >
            <Download className="size-5 transition-transform duration-300 group-hover/link:translate-y-0.5" />
            Download Tellora
          </LinkButton>
          <LinkButton
            href="#features"
            variant="outline"
            className="max-sm:w-full max-sm:max-w-xs"
          >
            Explore Features
          </LinkButton>
        </div>
        <p className="mt-4 text-[15px] text-muted-foreground">
          macOS 14 Sonoma or newer · Android 10 or newer
        </p>
      </Container>
      <HeroScene />
    </section>
  )
}
