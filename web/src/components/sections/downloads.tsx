import { useState, type ReactNode } from "react"
import { Check, Copy, Download } from "lucide-react"
import { MacBuddy, PhoneBuddy } from "@/components/buddies/buddies"
import { LinkButton } from "@/components/site/link-button"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { cn } from "@/lib/utils"
import { getDownload, type Download as Release } from "@/lib/downloads"

function DownloadAction({
  release,
  children,
  className,
}: {
  release: Release
  children: ReactNode
  className?: string
}) {
  if (!release.href)
    return (
      <p className="rounded-full border-2 border-dashed border-line px-6 py-3 text-center text-muted-foreground">
        Download not available yet
      </p>
    )
  return (
    <LinkButton href={release.href} download="" className={className}>
      <Download className="size-5 transition-transform duration-300 group-hover/link:translate-y-0.5" />
      {children}
    </LinkButton>
  )
}

function Checksum({ value }: { value: string }) {
  const [copied, setCopied] = useState(false)
  return (
    <button
      type="button"
      onClick={async () => {
        await navigator.clipboard.writeText(value)
        setCopied(true)
        setTimeout(() => setCopied(false), 2000)
      }}
      aria-label={copied ? "Checksum copied" : "Copy the full SHA-256 checksum"}
      className="inline-flex items-center gap-2 rounded font-mono text-sm underline-offset-4 focus-ring hover:underline"
    >
      {value.slice(0, 8)}…{value.slice(-8)}
      {copied ? (
        <Check className="size-4" strokeWidth={3} />
      ) : (
        <Copy className="size-4" />
      )}
    </button>
  )
}

function DownloadCard({
  name,
  buddy,
  className,
  release,
  requirement,
  builtWith,
  format,
}: {
  name: string
  buddy: ReactNode
  className: string
  release: Release
  requirement: ReactNode
  builtWith: string
  format: string
}) {
  const rows: [string, ReactNode][] = [
    ["Requires", requirement],
    ["Built with", builtWith],
    ["Format", release.size ? `${format}, ${release.size}` : format],
    [
      "File",
      <span className="font-mono text-sm leading-6 break-all">
        {release.file}
      </span>,
    ],
  ]
  if (release.sha256)
    rows.push(["SHA-256", <Checksum value={release.sha256} />])

  return (
    <article
      className={cn(
        "group/card relative flex h-full flex-col rounded-[34px] p-6 sm:p-9",
        className
      )}
    >
      {buddy}
      <h3 className="display text-[clamp(2.75rem,6vw,4rem)]">{name}</h3>
      <p className="mt-2 text-lg text-muted-foreground tabular-nums">
        Version {release.version}
      </p>
      <dl className="mt-8 mb-9 flex-1 border-t-2 border-line">
        {rows.map(([term, value]) => (
          <div
            key={term}
            className="grid grid-cols-[6.25rem_1fr] gap-3 border-b-2 border-line py-3"
          >
            <dt className="text-muted-foreground">{term}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      <DownloadAction release={release} className="w-full">
        Download for {name}
      </DownloadAction>
    </article>
  )
}

export function Downloads() {
  return (
    <Section id="downloads" tone="grape">
      <SectionHeading
        id="downloads"
        align="center"
        lines={["Bring your Android", "to your Mac."]}
      >
        Everything you need. Two installs. One seamless connection.
      </SectionHeading>
      <div className="mt-40 grid gap-x-5 gap-y-36 sm:mt-48 lg:grid-cols-2">
        <Reveal>
          <DownloadCard
            name="macOS"
            className="tone-sun"
            buddy={
              <MacBuddy className="absolute right-6 bottom-[calc(100%-6px)] w-[210px] transition-transform duration-500 ease-[cubic-bezier(0.3,1.8,0.5,1)] group-hover/card:-translate-y-2 sm:right-10 sm:w-[270px]" />
            }
            release={getDownload("mac")}
            requirement="macOS 14 Sonoma or newer, on a Mac with Apple silicon"
            builtWith="Swift and SwiftUI"
            format="ZIP"
          />
        </Reveal>
        <Reveal delay={0.08}>
          <DownloadCard
            name="Android"
            className="tone-mint"
            buddy={
              <span className="absolute right-10 bottom-full h-[130px] w-[124px] overflow-x-visible overflow-y-clip sm:right-14 sm:h-[170px] sm:w-[156px]">
                <PhoneBuddy className="w-full translate-y-3 rotate-6 transition-transform duration-500 ease-[cubic-bezier(0.3,1.8,0.5,1)] group-hover/card:translate-y-0" />
              </span>
            }
            release={getDownload("android")}
            requirement="Android 10 or newer"
            builtWith="Kotlin and Jetpack Compose"
            format="APK"
          />
        </Reveal>
      </div>
      <p className="mt-8 text-center text-pretty text-muted-foreground">
        Tellora is distributed directly and is not listed on the Mac App Store
        or Google Play.
      </p>
    </Section>
  )
}
