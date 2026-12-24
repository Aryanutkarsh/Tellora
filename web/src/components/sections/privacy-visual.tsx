import { useEffect, useRef, useState } from "react"
import { LockKeyhole } from "lucide-react"
import { MacBuddy, PhoneBuddy } from "@/components/buddies/buddies"
import { useReducedMotion } from "@/hooks/use-media-query"
import { canEncrypt, seal, type Sealed } from "@/lib/cipher"

const HEX = "0123456789abcdef"
const START = "Running late, 10 minutes!"

/** Shows text by settling it, left to right, out of random hex. */
function useScramble(text: string, reduced: boolean) {
  const ref = useRef<HTMLParagraphElement>(null)
  useEffect(() => {
    const el = ref.current
    if (!el) return
    if (reduced) {
      el.textContent = text
      return
    }
    const began = performance.now()
    let frame = 0
    const draw = (now: number) => {
      const done = Math.min(1, (now - began) / 650)
      const settled = Math.floor(text.length * done)
      let out = text.slice(0, settled)
      for (let i = settled; i < text.length; i++)
        out +=
          text[i] === " " ? " " : HEX[Math.floor(Math.random() * HEX.length)]
      el.textContent = out
      if (done < 1) frame = requestAnimationFrame(draw)
    }
    frame = requestAnimationFrame(draw)
    return () => cancelAnimationFrame(frame)
  }, [text, reduced])
  return ref
}

/** Type on the phone, and watch the message really be encrypted on the way. */
export function PrivacyVisual() {
  const [text, setText] = useState(START)
  const [sealed, setSealed] = useState<Sealed>({ hex: "", opened: START })
  const [works] = useState(canEncrypt)
  const cipher = useScramble(sealed.hex, useReducedMotion())

  useEffect(() => {
    if (!works) return
    let current = true
    seal(text)
      .then((result) => current && setSealed(result))
      .catch(() => {})
    return () => {
      current = false
    }
  }, [text, works])

  return (
    <div>
      <div className="grid items-stretch gap-x-3 gap-y-3 lg:grid-cols-[1fr_1.25fr_1fr]">
        <div className="tone-mint relative flex flex-col rounded-[30px] p-6">
          <span className="absolute bottom-full left-8 h-[142px] w-[108px] overflow-x-visible overflow-y-clip">
            <PhoneBuddy className="w-full translate-y-3 -rotate-6" />
          </span>
          <label
            htmlFor="secret"
            className="relative font-heading text-2xl font-extrabold tracking-[-0.02em]"
          >
            Type on the phone
          </label>
          <textarea
            id="secret"
            rows={3}
            maxLength={80}
            value={text}
            onChange={(event) => setText(event.target.value)}
            autoComplete="off"
            className="relative mt-3 w-full flex-1 resize-none rounded-[20px] bg-white p-4 text-lg leading-snug font-medium focus-ring"
          />
        </div>
        <div className="flex flex-col rounded-[30px] border-2 border-dashed border-white/30 p-6">
          <p className="flex items-center gap-2.5 font-heading text-2xl font-extrabold tracking-[-0.02em]">
            <LockKeyhole className="size-6 text-sun" strokeWidth={2.5} />
            What the network sees
          </p>
          <p
            ref={cipher}
            aria-label="The message as encrypted bytes"
            className="mt-4 min-h-[13.5em] flex-1 font-mono text-[15px] leading-[1.8] break-words text-sun lg:min-h-[12em]"
          />
          <p className="mt-3 text-[15px] text-muted-foreground">
            {works
              ? "Encrypted here in your browser with AES-256-GCM, the cipher Tellora uses. Nothing you type is sent anywhere."
              : "Open this page over HTTPS to see your message encrypted."}
          </p>
        </div>
        <div className="tone-sun relative flex flex-col rounded-[30px] p-6 max-lg:mt-[110px]">
          <MacBuddy className="absolute right-6 bottom-[calc(100%-5px)] w-[176px]" />
          <p className="font-heading text-2xl font-extrabold tracking-[-0.02em]">
            Read on the Mac
          </p>
          <p
            aria-live="polite"
            className="mt-3 min-h-[6.2rem] flex-1 rounded-[20px] bg-white p-4 text-lg leading-snug font-medium break-words"
          >
            {sealed.opened}
          </p>
        </div>
      </div>
    </div>
  )
}
