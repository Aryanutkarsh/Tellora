import { useId, useState } from "react"
import { Switch } from "@base-ui/react/switch"
import { cn } from "@/lib/utils"
import { site } from "@/site.config"
import { Card, GroupTitle, ScreenHeader } from "../parts"

export function Toggle({
  label,
  hint,
  checked,
  onChange,
}: {
  label: string
  hint?: string
  checked: boolean
  onChange: (checked: boolean) => void
}) {
  const id = useId()
  return (
    <div className="flex items-center justify-between gap-4">
      <div>
        <p id={id} className="text-sm">
          {label}
        </p>
        {hint && <p className="mt-0.5 text-xs text-muted-foreground">{hint}</p>}
      </div>
      <Switch.Root
        aria-labelledby={id}
        checked={checked}
        onCheckedChange={onChange}
        className="flex h-[22px] w-[38px] shrink-0 rounded-full bg-white/18 p-0.5 focus-ring transition-colors data-checked:bg-primary"
      >
        <Switch.Thumb className="size-[18px] rounded-full bg-white transition-transform data-checked:translate-x-4" />
      </Switch.Root>
    </div>
  )
}

const TOGGLES = [
  { label: "Open Tellora at login", on: true },
  { label: "Show in menu bar", on: true },
  { label: "Show banners for phone notifications", on: true },
  { label: "Alert when the phone's battery is low or full", on: true },
  { label: "Show the floating call panel", on: true },
]

export function SettingsScreen() {
  const [values, setValues] = useState(TOGGLES.map((t) => t.on))
  const [quality, setQuality] = useState<"Smooth" | "Sharp">("Smooth")

  return (
    <>
      <ScreenHeader
        title="Settings"
        subtitle="How Tellora behaves on this Mac."
      />
      <Card className="mt-5 divide-y divide-white/8 px-4">
        {TOGGLES.map((toggle, i) => (
          <div key={toggle.label} className="py-2.5">
            <Toggle
              label={toggle.label}
              checked={values[i]}
              onChange={(on) =>
                setValues((all) => all.map((v, j) => (j === i ? on : v)))
              }
            />
          </div>
        ))}
      </Card>
      <GroupTitle>Remote Control</GroupTitle>
      <Card className="p-4">
        <div className="flex items-center justify-between gap-4">
          <p className="text-sm">Quality</p>
          <div className="flex rounded-[8px] bg-black/30 p-0.5">
            {(["Smooth", "Sharp"] as const).map((option) => (
              <button
                key={option}
                type="button"
                aria-pressed={quality === option}
                onClick={() => setQuality(option)}
                className={cn(
                  "h-7 rounded-[6px] px-4 text-[13px] focus-ring transition-colors",
                  quality === option
                    ? "bg-white/18 font-medium"
                    : "text-muted-foreground hover:text-foreground"
                )}
              >
                {option}
              </button>
            ))}
          </div>
        </div>
        <p className="mt-2 text-xs text-muted-foreground">
          {quality === "Smooth"
            ? "1280 px at 6 Mbit/s. Less delay and fewer stalls on a busy network."
            : "1920 px at 12 Mbit/s. A sharper picture that uses more data."}
        </p>
      </Card>
      <GroupTitle>About</GroupTitle>
      <Card className="divide-y divide-white/8 px-4 py-1 text-[13px]">
        {[
          ["Version", site.downloads.mac.version],
          ["Phone app included", site.downloads.android.version],
          ["Received files", "Downloads › Tellora"],
        ].map(([label, value]) => (
          <div key={label} className="flex justify-between gap-4 py-2.5">
            <span>{label}</span>
            <span className="text-muted-foreground tabular-nums">{value}</span>
          </div>
        ))}
      </Card>
    </>
  )
}
