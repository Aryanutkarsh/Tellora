import { Author } from "@/components/sections/author"
import { Connect } from "@/components/sections/connect"
import { Demo } from "@/components/sections/demo"
import { Downloads } from "@/components/sections/downloads"
import { Faq } from "@/components/sections/faq"
import { Features } from "@/components/sections/features"
import { Footer } from "@/components/sections/footer"
import { Hero } from "@/components/sections/hero"
import { Nav } from "@/components/sections/nav"
import { Performance } from "@/components/sections/performance"
import { Privacy } from "@/components/sections/privacy"
import { Setup } from "@/components/sections/setup"

export function App() {
  return (
    <>
      <a
        href="#main"
        className="sr-only z-[60] rounded-full bg-primary px-5 py-3 text-white focus:not-sr-only focus:fixed focus:top-3 focus:left-3"
      >
        Skip to content
      </a>
      <Nav />
      <main id="main">
        <Hero />
        <Demo />
        <Features />
        <Connect />
        <Privacy />
        <Performance />
        <Downloads />
        <Setup />
        <Faq />
        <Author />
      </main>
      <Footer />
    </>
  )
}

export default App
