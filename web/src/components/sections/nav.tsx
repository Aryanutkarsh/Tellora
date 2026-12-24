import { useEffect, useState } from "react"
import { Menu, X } from "lucide-react"
import { GitHubIcon } from "@/components/site/icons"
import { LinkButton } from "@/components/site/link-button"
import { Logo } from "@/components/site/logo"
import { cn } from "@/lib/utils"
import { site } from "@/site.config"

const LINKS = [
  { href: "#features", label: "Features" },
  { href: "#how-it-works", label: "How It Works" },
  { href: "#privacy", label: "Privacy" },
  { href: "#downloads", label: "Downloads" },
  { href: "#faq", label: "FAQ" },
]

/** The link whose section is crossing the middle of the screen. */
function useCurrentSection() {
  const [current, setCurrent] = useState("")
  useEffect(() => {
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries)
          if (entry.isIntersecting) setCurrent(`#${entry.target.id}`)
      },
      { rootMargin: "-50% 0px -50% 0px" }
    )
    for (const el of document.querySelectorAll("main > section[id]"))
      observer.observe(el)
    return () => observer.disconnect()
  }, [])
  return current
}

export function Nav() {
  const [open, setOpen] = useState(false)
  const current = useCurrentSection()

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
    <header className="fixed inset-x-0 top-3 z-50 px-3 sm:top-4">
      <div
        className={cn(
          "tone-white mx-auto max-w-[1120px] rounded-[34px] shadow-[0_10px_34px_-12px_rgb(28_15_63/0.45)]"
        )}
      >
        <div className="flex h-[62px] items-center justify-between gap-4 pr-2.5 pl-4">
          <Logo />
          <nav aria-label="Main" className="hidden lg:block">
            <ul className="flex">
              {LINKS.map((link) => (
                <li key={link.href}>
                  <a
                    href={link.href}
                    aria-current={current === link.href ? "true" : undefined}
                    className="block rounded-full px-4 py-2 text-[15px] font-medium focus-ring transition-colors duration-300 hover:bg-lilac aria-[current]:bg-lilac"
                  >
                    {link.label}
                  </a>
                </li>
              ))}
            </ul>
          </nav>
          <div className="flex items-center gap-1">
            <a
              href={site.github}
              target="_blank"
              rel="noreferrer"
              aria-label="Tellora on GitHub"
              className="hidden size-11 place-items-center rounded-full focus-ring transition-colors hover:bg-lilac sm:grid"
            >
              <GitHubIcon className="size-5" />
            </a>
            <button
              type="button"
              aria-expanded={open}
              aria-controls="mobile-menu"
              aria-label={open ? "Close menu" : "Open menu"}
              onClick={() => setOpen((value) => !value)}
              className="grid size-11 place-items-center rounded-full focus-ring transition-colors hover:bg-lilac lg:hidden"
            >
              {open ? <X className="size-5" /> : <Menu className="size-5" />}
            </button>
            <LinkButton href="#downloads" size="sm">
              <span>
                Download<span className="max-sm:sr-only"> Tellora</span>
              </span>
            </LinkButton>
          </div>
        </div>
        <div
          id="mobile-menu"
          inert={!open}
          className={cn(
            "grid transition-[grid-template-rows,visibility] duration-400 ease-[cubic-bezier(0.2,0.9,0.25,1)] lg:hidden",
            open ? "visible grid-rows-[1fr]" : "invisible grid-rows-[0fr]"
          )}
        >
          <nav aria-label="Mobile" className="overflow-hidden">
            <ul className="px-3 pt-1 pb-4">
              {[...LINKS, { href: site.github, label: "GitHub" }].map(
                (link) => (
                  <li key={link.href}>
                    <a
                      href={link.href}
                      onClick={() => setOpen(false)}
                      className="block rounded-2xl px-3 py-3 font-heading text-2xl font-bold tracking-[-0.02em] focus-ring -outline-offset-2! hover:bg-lilac"
                    >
                      {link.label}
                    </a>
                  </li>
                )
              )}
            </ul>
          </nav>
        </div>
      </div>
    </header>
  )
}
