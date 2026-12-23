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

export function Footer() {
  return (
    <footer className="border-t border-line bg-ink-2 py-14">
      <Container>
        <div className="flex flex-col gap-10 md:flex-row md:justify-between">
          <div>
            <Logo />
            <p className="mt-3 max-w-xs text-pretty text-muted-foreground">
              {site.tagline}
            </p>
          </div>
          <nav aria-label="Footer">
            <ul className="flex flex-wrap gap-x-7 gap-y-1">
              {LINKS.map((link) => (
                <li key={link.href}>
                  <a
                    href={link.href}
                    className="block rounded py-2 text-foreground/80 focus-ring transition-colors hover:text-foreground"
                  >
                    {link.label}
                  </a>
                </li>
              ))}
            </ul>
          </nav>
        </div>
        <div className="mt-12 flex flex-col gap-3 border-t border-line pt-6 text-sm text-muted-foreground md:flex-row md:justify-between">
          <p>
            © 2026 Tellora. Built with care. Released under the MIT license.
          </p>
          <p className="tabular-nums">
            macOS {mac.version} · Android {android.version}
          </p>
        </div>
      </Container>
    </footer>
  )
}
