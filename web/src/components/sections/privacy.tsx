import { SleepyCloud } from "@/components/buddies/buddies"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { PrivacyVisual } from "./privacy-visual"

const ABSENT = ["account", "cloud", "internet"]

const PROTECTIONS = [
  {
    term: "QR-code pairing",
    text: "You pair once, by scanning a code on your Mac's screen with the phone.",
  },
  {
    term: "32-byte random key",
    text: "The code carries a random pairing key that only your two devices hold.",
  },
  {
    term: "HMAC-SHA256",
    text: "On every connection, each side proves it has the key before anything is shared.",
  },
  {
    term: "AES-256-GCM",
    text: "Everything after that is encrypted, with a separate key for each direction.",
  },
  {
    term: "SHA-256",
    text: "Received files are checked against the original when they arrive.",
  },
  {
    term: "Android Keystore",
    text: "Protects the pairing key on the phone, and it's kept out of Android backups.",
  },
  {
    term: "Apple's App Sandbox",
    text: "The Mac app runs inside it, so macOS limits what the app can reach.",
  },
]

export function Privacy() {
  return (
    <Section id="privacy" tone="ink">
      <SectionHeading
        id="privacy"
        lines={["Your data stays yours."]}
        align="center"
      >
        Your devices communicate directly. Your data doesn't need to visit
        someone else's server.
      </SectionHeading>
      <Reveal className="mt-40">
        <PrivacyVisual />
      </Reveal>
      <div className="mt-24 grid gap-14 lg:mt-32 lg:grid-cols-[5fr_7fr] lg:gap-20">
        <Reveal>
          <SleepyCloud className="mb-10 w-[210px] text-[#c9b8ff] sm:w-[260px]" />
          <ul className="display text-[clamp(2.1rem,3.5vw,2.9rem)] leading-[1.04]!">
            {ABSENT.map((word) => (
              <li key={word}>
                No {word}
                {word === "cloud" ? "." : " required."}
              </li>
            ))}
          </ul>
          <p className="mt-6 max-w-md text-lg leading-relaxed text-pretty text-muted-foreground">
            Tellora only talks to the devices you've paired, over your local
            network or a USB cable. There is no Tellora server for your data to
            pass through.
          </p>
        </Reveal>
        <Reveal className="self-end">
          <dl className="border-t-2 border-line">
            {PROTECTIONS.map((item) => (
              <div
                key={item.term}
                className="grid gap-1 border-b-2 border-line py-4 sm:grid-cols-[13rem_1fr] sm:gap-6"
              >
                <dt className="font-heading text-xl leading-7 font-bold tracking-[-0.01em] text-sun">
                  {item.term}
                </dt>
                <dd className="leading-7 text-pretty text-muted-foreground">
                  {item.text}
                </dd>
              </div>
            ))}
          </dl>
        </Reveal>
      </div>
    </Section>
  )
}
