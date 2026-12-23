import { useEffect, useState } from "react"
import { Menu, X } from "lucide-react"
import { GitHubIcon } from "@/components/site/icons"
import { LinkButton } from "@/components/site/link-button"
import { Logo } from "@/components/site/logo"
import { Container } from "@/components/site/section"
import { cn } from "@/lib/utils"
import { site } from "@/site.config"

const LINKS = [
  { href: "#features", label: "Features" },
  { href: "#how-it-works", label: "How It Works" },
  { href: "#privacy", label: "Privacy" },
  { href: "#downloads", label: "Downloads" },
  { href: "#faq", label: "FAQ" },
]

export function Nav() {
  const [open, setOpen] = useState(false)

  useEffect(() => {
    if (!open) return
    const wide = window.matchMedia("(min-width: 1024px)")
    const close = () => setOpen(false)
    const onKey = (event: KeyboardEvent) => event.key === "Escape" && close()
    wide.addEventListener("change", close)
    window.addEventListener("keydown", onKey)
    return () => {
      wide.removeEventListener("change", close)
      window.removeEventListener("keydown", onKey)
    }
  }, [open])

  return (
    <header
      className={cn(
        "sticky top-0 z-50 border-b border-line backdrop-blur-xl transition-colors",
        open ? "bg-ink" : "bg-ink/75"
      )}
    >
      <Container className="flex h-16 items-center justify-between gap-6">
        <Logo />
        <nav aria-label="Main" className="hidden lg:block">
          <ul className="flex gap-1">
            {LINKS.map((link) => (
              <li key={link.href}>
                <a
                  href={link.href}
                  className="rounded-full px-3.5 py-2 text-sm text-foreground/75 focus-ring transition-colors hover:text-foreground"
                >
                  {link.label}
                </a>
              </li>
            ))}
          </ul>
        </nav>
        <div className="flex items-center gap-2">
          <a
            href={site.github}
            target="_blank"
            rel="noreferrer"
            className="hidden h-9 items-center gap-2 rounded-full px-3 text-sm text-foreground/75 focus-ring transition-colors hover:text-foreground sm:flex"
          >
            <GitHubIcon className="size-[18px]" />
            GitHub
          </a>
          <LinkButton href="#downloads" size="sm">
            <span>
              Download<span className="max-sm:sr-only"> Tellora</span>
            </span>
          </LinkButton>
          <button
            type="button"
            aria-expanded={open}
            aria-controls="mobile-menu"
            aria-label={open ? "Close menu" : "Open menu"}
            onClick={() => setOpen((value) => !value)}
            className="-mr-2 grid size-11 place-items-center rounded-full focus-ring lg:hidden"
          >
            {open ? <X className="size-5" /> : <Menu className="size-5" />}
          </button>
        </div>
      </Container>
      <div
        id="mobile-menu"
        inert={!open}
        className={cn(
          "absolute inset-x-0 top-full grid border-line bg-ink transition-[grid-template-rows,visibility] duration-300 ease-out lg:hidden",
          open
            ? "visible grid-rows-[1fr] border-b"
            : "invisible grid-rows-[0fr]"
        )}
      >
        <nav aria-label="Mobile" className="overflow-hidden">
          <Container>
            <ul className="divide-y divide-line py-2">
              {[...LINKS, { href: site.github, label: "GitHub" }].map(
                (link) => (
                  <li key={link.href}>
                    <a
                      href={link.href}
                      onClick={() => setOpen(false)}
                      className="block py-4 text-xl font-medium tracking-[-0.02em] focus-ring"
                    >
                      {link.label}
                    </a>
                  </li>
                )
              )}
            </ul>
          </Container>
        </nav>
      </div>
    </header>
  )
}
