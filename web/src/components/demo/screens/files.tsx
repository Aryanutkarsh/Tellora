import { useEffect, useState } from "react"
import {
  ArrowDownLeft,
  ArrowUpRight,
  Check,
  File,
  FileText,
  FileUp,
  Film,
  Image,
  type LucideIcon,
} from "lucide-react"
import { MacButton } from "@/components/mockups/atoms"
import { Card, GroupTitle, ScreenHeader } from "../parts"

type Transfer = {
  id: number
  name: string
  icon: LucideIcon
  /** Megabytes. */
  size: number
  done: number
  toPhone: boolean
  /** Ticks left on the integrity check once every byte has arrived. */
  verify: number
}

const TICK_MS = 100
/** The measured Wi-Fi speed, 10.8 MiB/s, in MB/s. */
const SPEED = 11.3
const VERIFY_TICKS = 8

const SAMPLES: Pick<Transfer, "name" | "icon" | "size">[] = [
  { name: "Lease-agreement.pdf", icon: FileText, size: 18.4 },
  { name: "Weekend-photos.zip", icon: File, size: 42.6 },
  { name: "Boarding-pass.png", icon: Image, size: 6.2 },
]

const INITIAL: Transfer[] = [
  {
    id: 3,
    name: "Trip-to-Hampi.mp4",
    icon: Film,
    size: 68.2,
    done: 0,
    toPhone: false,
    verify: VERIFY_TICKS,
  },
  {
    id: 2,
    name: "Slides-final.key",
    icon: FileText,
    size: 24.1,
    done: 24.1,
    toPhone: true,
    verify: 0,
  },
  {
    id: 1,
    name: "IMG_2041.jpg",
    icon: Image,
    size: 4.8,
    done: 4.8,
    toPhone: false,
    verify: 0,
  },
]

const finished = (t: Transfer) => t.done >= t.size && t.verify === 0

function advance(list: Transfer[]): Transfer[] {
  // Oldest unfinished transfer first, one at a time.
  const index = list.findLastIndex((t) => !finished(t))
  if (index < 0) return list
  return list.map((t, i) => {
    if (i !== index) return t
    if (t.done < t.size)
      return { ...t, done: Math.min(t.size, t.done + (SPEED * TICK_MS) / 1000) }
    return { ...t, verify: t.verify - 1 }
  })
}

function detail(t: Transfer, active: boolean) {
  const size = `${t.size} MB`
  if (finished(t))
    return `${size} · ${t.toPhone ? "Sent" : "Saved to Downloads › Tellora"}`
  if (t.done >= t.size) return `${size} · Verifying SHA-256…`
  if (!active) return `${size} · Waiting to send`
  return `${t.done.toFixed(1)} MB of ${size} · ${SPEED} MB/s`
}

export function FilesScreen({ active }: { active: boolean }) {
  const [transfers, setTransfers] = useState(INITIAL)
  const busy = transfers.some((t) => !finished(t))
  const current = transfers.findLast((t) => !finished(t))

  useEffect(() => {
    if (!active || !busy) return
    const timer = setInterval(() => setTransfers(advance), TICK_MS)
    return () => clearInterval(timer)
  }, [active, busy])

  const send = () =>
    setTransfers((list) => {
      const id = Math.max(...list.map((t) => t.id)) + 1
      const sample = SAMPLES[id % SAMPLES.length]
      const next = {
        ...sample,
        id,
        done: 0,
        toPhone: true,
        verify: VERIFY_TICKS,
      }
      return [next, ...list].slice(0, 5)
    })

  return (
    <>
      <ScreenHeader
        title="File Transfer"
        subtitle="Files from the phone are saved to Downloads › Tellora."
      />
      <div className="mt-5 grid justify-items-center rounded-[14px] border-[1.5px] border-dashed border-white/20 px-4 py-6 text-center">
        <FileUp className="size-8 text-muted-foreground" strokeWidth={1.3} />
        <p className="mt-2.5 text-[15px] font-semibold">
          Drop files here to send them to your phone
        </p>
        <p className="mt-0.5 text-xs text-muted-foreground">
          Or share from the phone: Share → Send file to computer
        </p>
        <MacButton
          className="mt-3"
          onClick={send}
          disabled={transfers.filter((t) => !finished(t)).length > 2}
        >
          Send a sample file
        </MacButton>
      </div>
      <GroupTitle>Transfers</GroupTitle>
      <Card className="divide-y divide-white/8 px-3 py-1">
        {transfers.map((t) => {
          const Direction = t.toPhone ? ArrowUpRight : ArrowDownLeft
          return (
            <div key={t.id} className="flex items-center gap-3 py-2.5">
              <t.icon
                className="size-6 shrink-0 text-muted-foreground"
                strokeWidth={1.4}
              />
              <div className="min-w-0 flex-1">
                <p className="flex items-center gap-1.5 text-sm">
                  <Direction
                    className={
                      t.toPhone
                        ? "size-3.5 shrink-0 text-violet-soft"
                        : "size-3.5 shrink-0 text-green"
                    }
                  />
                  <span className="truncate">{t.name}</span>
                </p>
                {!finished(t) && (
                  <div className="my-1.5 h-1 overflow-hidden rounded-full bg-white/12">
                    <div
                      className="h-full origin-left rounded-full bg-violet"
                      style={{ transform: `scaleX(${t.done / t.size})` }}
                    />
                  </div>
                )}
                <p className="text-xs text-muted-foreground tabular-nums">
                  {detail(t, t === current)}
                </p>
              </div>
              {finished(t) && <Check className="size-4 text-green" />}
            </div>
          )
        })}
      </Card>
    </>
  )
}
