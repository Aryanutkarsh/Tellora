import { useState } from "react"
import { MacBuddy, PhoneBuddy } from "@/components/buddies/buddies"
import { Logo } from "@/components/site/logo"
import { Container } from "@/components/site/section"
import { site } from "@/site.config"

const LINKS = [
  { href: "#features", label: "Features" },
  { href: "#downloads", label: "Downloads" },
  { href: "#privacy", label: "Privacy" },
  { href: "#faq", label: "FAQ" },
  { href: site.github, label: "GitHub" },
]

const { mac, android } = site.downloads

/** Both devices doze at the end of the page. They wake when you come near. */
function Dozing() {
  const [awake, setAwake] = useState(false)
  const mood = awake ? "happy" : "asleep"
  return (
    <div
      aria-hidden="true"
      onPointerEnter={() => setAwake(true)}
      onPointerLeave={() => setAwake(false)}
      className="flex items-end gap-5 self-center text-[#c9b8ff] sm:gap-8 md:self-end"
    >
      <span className="block h-[118px] w-[84px] overflow-x-visible overflow-y-visible sm:h-[150px] sm:w-[104px]">
        <span className="block h-full origin-bottom animate-breathe">
          <PhoneBuddy
            mood={mood}
            className="w-full [clip-path:inset(-60px_-60px_24%_-20px)]"
          />
        </span>
      </span>
      <span className="block w-[190px] origin-bottom animate-breathe [animation-delay:-1.6s] sm:w-[250px]">
        <MacBuddy mood={mood} className="w-full" />
      </span>
    </div>
  )
}

export function Footer() {
  return (
    <footer className="tone-ink relative -mt-(--panel-r) overflow-hidden rounded-t-(--panel-r) pt-20 sm:pt-24">
      <Container>
        <div className="flex flex-col gap-14 md:flex-row md:items-end md:justify-between">
          <div className="pb-2 md:pb-10">
            <Logo />
            <p className="mt-4 max-w-xs text-lg text-pretty text-muted-foreground">
              {site.tagline}
            </p>
            <nav aria-label="Footer" className="mt-7">
              <ul className="flex flex-wrap gap-x-6">
                {LINKS.map((link) => (
                  <li key={link.href}>
                    <a
                      href={link.href}
                      className="block rounded py-2.5 text-lg font-semibold decoration-sun decoration-[3px] underline-offset-[6px] focus-ring hover:underline"
                    >
                      {link.label}
                    </a>
                  </li>
                ))}
              </ul>
            </nav>
          </div>
          <Dozing />
        </div>
      </Container>
      <div className="tone-grape relative">
        <Container className="flex flex-col gap-2 py-6 md:flex-row md:justify-between">
          <p>
            © 2026 Tellora. Built with care. Released under the MIT license.
          </p>
          <p className="tabular-nums">
            macOS {mac.version} · Android {android.version}
          </p>
        </Container>
      </div>
    </footer>
  )
}
