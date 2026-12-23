import { useState, type ReactNode } from "react"
import { Check, Copy, Download, Laptop, Smartphone } from "lucide-react"
import { LinkButton } from "@/components/site/link-button"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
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
      <p className="rounded-full border border-dashed border-white/20 px-6 py-3 text-center text-muted-foreground">
        Download not available yet
      </p>
    )
  return (
    <LinkButton href={release.href} download="" className={className}>
      <Download className="size-[18px]" />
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
      className="inline-flex items-center gap-2 rounded font-mono text-[13px] focus-ring transition-colors hover:text-violet-soft"
    >
      {value.slice(0, 8)}…{value.slice(-8)}
      {copied ? (
        <Check className="size-3.5 text-green" />
      ) : (
        <Copy className="size-3.5" />
      )}
    </button>
  )
}

function DownloadCard({
  name,
  icon,
  release,
  requirement,
  builtWith,
  format,
}: {
  name: string
  icon: ReactNode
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
      <span className="font-mono text-xs leading-6 break-all sm:text-[13px]">
        {release.file}
      </span>,
    ],
  ]
  if (release.sha256)
    rows.push(["SHA-256", <Checksum value={release.sha256} />])

  return (
    <article className="flex h-full flex-col rounded-[22px] border border-violet/30 bg-[linear-gradient(180deg,rgb(139_92_255/0.13),rgb(139_92_255/0.02)_55%)] p-6 transition-colors duration-300 hover:border-violet/60 sm:p-9">
      <div className="flex items-start justify-between">
        <div>
          <h3 className="text-3xl font-semibold tracking-[-0.03em]">{name}</h3>
          <p className="mt-1.5 text-muted-foreground tabular-nums">
            Version {release.version}
          </p>
        </div>
        <span className="text-violet-soft [&_svg]:size-11 [&_svg]:stroke-[1.2]">
          {icon}
        </span>
      </div>
      <dl className="mt-8 mb-9 flex-1 border-t border-line text-[15px]">
        {rows.map(([term, value]) => (
          <div
            key={term}
            className="grid grid-cols-[6.25rem_1fr] gap-3 border-b border-line py-3"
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
    <Section id="downloads" className="border-t border-line">
      <SectionHeading
        id="downloads"
        align="center"
        title="Bring your Android to your Mac."
      >
        Everything you need. Two installs. One seamless connection.
      </SectionHeading>
      <div className="mt-14 grid gap-4 sm:mt-16 lg:grid-cols-2">
        <Reveal>
          <DownloadCard
            name="macOS"
            icon={<Laptop />}
            release={getDownload("mac")}
            requirement="macOS 14 Sonoma or newer, on a Mac with Apple silicon"
            builtWith="Swift and SwiftUI"
            format="ZIP"
          />
        </Reveal>
        <Reveal delay={0.08}>
          <DownloadCard
            name="Android"
            icon={<Smartphone />}
            release={getDownload("android")}
            requirement="Android 10 or newer"
            builtWith="Kotlin and Jetpack Compose"
            format="APK"
          />
        </Reveal>
      </div>
      <p className="mt-8 text-center text-sm text-pretty text-muted-foreground">
        Tellora is distributed directly and is not listed on the Mac App Store
        or Google Play.
      </p>
    </Section>
  )
}
