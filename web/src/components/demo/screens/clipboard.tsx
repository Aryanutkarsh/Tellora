import { useState } from "react"
import { ArrowDownLeft, ArrowUpRight, Check, Copy, Image } from "lucide-react"
import { MacButton } from "@/components/mockups/atoms"
import { Card, GroupTitle, ScreenHeader, Status } from "../parts"
import { Toggle } from "./settings"

const HISTORY = [
  {
    id: 1,
    toPhone: false,
    text: "Table for four at 7, under Priya",
    time: "9:41:08",
  },
  {
    id: 2,
    toPhone: true,
    text: "https://developer.android.com/about",
    time: "9:38:52",
  },
  { id: 3, toPhone: true, image: "1920 × 1200", time: "9:30:17" },
  {
    id: 4,
    toPhone: false,
    text: "14 Lake View Road, 2nd floor",
    time: "9:12:40",
  },
]

export function ClipboardScreen() {
  const [copied, setCopied] = useState<number>()
  const [autoSend, setAutoSend] = useState(true)

  return (
    <>
      <ScreenHeader
        title="Clipboard"
        subtitle="Copy on one device, paste on the other."
      />
      <Card className="mt-5 p-4">
        <Toggle
          label="Send Mac clipboard to phone automatically"
          hint="Items marked private by password managers are never sent."
          checked={autoSend}
          onChange={setAutoSend}
        />
      </Card>
      <GroupTitle>Recent</GroupTitle>
      <Card className="divide-y divide-white/8 px-3 py-1">
        {HISTORY.map((entry) => (
          <div key={entry.id} className="flex items-center gap-3 py-2.5">
            {entry.toPhone ? (
              <ArrowUpRight className="size-4 shrink-0 text-violet-soft" />
            ) : (
              <ArrowDownLeft className="size-4 shrink-0 text-green" />
            )}
            {entry.image && (
              <span className="grid h-9 w-14 shrink-0 place-items-center rounded-md bg-violet-deep/60">
                <Image className="size-4" />
              </span>
            )}
            <div className="min-w-0 flex-1">
              <p className="truncate text-sm">
                {entry.text ?? "Image to phone"}
              </p>
              <p className="text-xs text-muted-foreground tabular-nums">
                {entry.image && `${entry.image} · `}
                {entry.toPhone ? "To phone" : "From phone"} · {entry.time}
              </p>
            </div>
            <MacButton
              onClick={() => setCopied(entry.id)}
              aria-label={`Copy again: ${entry.text ?? "image"}`}
            >
              {copied === entry.id ? (
                <Check className="text-green" />
              ) : (
                <Copy />
              )}
              <span className="hidden @lg:inline">
                {copied === entry.id ? "Copied" : "Copy Again"}
              </span>
            </MacButton>
          </div>
        ))}
      </Card>
      <Status>{copied ? "Sample item copied" : ""}</Status>
    </>
  )
}
