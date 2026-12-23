import { Download } from "lucide-react"
import SplitText from "@/components/SplitText"
import { LinkButton } from "@/components/site/link-button"
import { Reveal } from "@/components/site/reveal"
import { Container } from "@/components/site/section"
import { HeroScene } from "./hero-scene"

const LINES = ["Your Android.", "Your Mac.", "Finally, together."]

export function Hero() {

  return (
    <section
      id="top"
      className="relative overflow-x-clip pt-12 pb-16 sm:pt-14 sm:pb-24"
    >
      <div
        aria-hidden="true"
        className="absolute inset-x-0 top-0 h-[1100px] bg-[radial-gradient(58%_46%_at_58%_66%,rgb(110_66_230/0.34),transparent_72%)]"
      />
      <Container className="relative">
        <div className="text-center">
          <p className="inline-block rounded-full border border-violet/35 bg-violet/10 px-3.5 py-1.5 font-mono text-xs font-medium tracking-[0.08em] text-violet-soft">
            ANDROID × macOS
          </p>
          <h1 className="mt-6 text-[clamp(2.75rem,7.4vw,5.75rem)] display leading-[0.98]!">
            <span className="sr-only">{LINES.join(" ")}</span>
            <span aria-hidden="true">
              {LINES.map((line, i) => (
                <span key={line} className="block">
                  <SplitText
                    text={line}
                    tag="span"
                    splitType="words"
                    effect="blur"
                    trigger="load"
                    delay={130}
                    duration={0.9 + i * 0.3}
                    className={i === 2 ? "pb-[0.1em] text-violet-soft" : ""}
                  />
                </span>
              ))}
            </span>
          </h1>
          <p className="mx-auto mt-5 max-w-[41rem] text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
            Your phone's notifications, calls, clipboard, files and screen —
            seamlessly connected to your Mac. No cloud. No account. No internet
            needed.
          </p>
          <div className="mt-8 flex flex-col items-center justify-center gap-3 sm:flex-row">
            <LinkButton href="#downloads" className="max-sm:w-full max-sm:max-w-xs">
              <Download className="size-[18px]" />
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
          <p className="mt-5 text-sm text-muted-foreground">
            macOS 14 Sonoma or newer · Android 10 or newer
          </p>
        </div>
        <Reveal className="mt-12">
          <HeroScene />
        </Reveal>
      </Container>
    </section>
  )
}
