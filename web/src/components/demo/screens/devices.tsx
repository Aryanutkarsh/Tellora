import { useState } from "react"
import { Lock, QrCode, Smartphone } from "lucide-react"
import { MacButton, SampleQr } from "@/components/mockups/atoms"
import { Card, GroupTitle, ScreenHeader } from "../parts"

const DETAILS = [
  ["Connection", "Same Wi-Fi"],
  ["This Mac", "192.168.1.24, port 8765"],
  ["Encryption", "AES-256-GCM"],
  ["Phone app", "Tellora 2.1.12"],
]

export function DevicesScreen() {
  const [pairing, setPairing] = useState(false)

  return (
    <>
      <ScreenHeader
        title="Devices"
        subtitle="Phones paired with this Mac. Only paired phones can connect."
        action={
          <MacButton
            tone={pairing ? "plain" : "primary"}
            onClick={() => setPairing((open) => !open)}
            aria-expanded={pairing}
          >
            {!pairing && <QrCode />}
            {pairing ? "Cancel" : "Pair Phone"}
          </MacButton>
        }
      />
      {pairing ? (
        <Card className="mt-5 grid animate-screen-in justify-items-center px-6 py-7 text-center">
          <h4 className="text-lg font-bold">Pair Your Phone</h4>
          <p className="mt-1 max-w-sm text-[13px] text-muted-foreground">
            Open Tellora on your phone, tap{" "}
            <strong className="text-foreground">Pair with PC or Mac</strong>,
            and scan this code.
          </p>
          <SampleQr className="mt-5 size-48" />
          <p className="mt-4 text-xs text-muted-foreground">
            A sample pattern. The real code carries a one-time key.
          </p>
        </Card>
      ) : (
        <div className="animate-screen-in">
          <Card className="mt-5 flex items-center gap-4 p-4">
            <span className="grid size-12 place-items-center rounded-xl bg-white/8">
              <Smartphone className="size-6" strokeWidth={1.5} />
            </span>
            <div className="min-w-0 flex-1">
              <p className="font-semibold">Galaxy S24</p>
              <p className="text-[13px] text-muted-foreground">
                Paired 23 Dec 2026
              </p>
            </div>
            <span className="flex items-center gap-1.5 text-[13px] font-medium text-green">
              <Lock className="size-3.5" />
              Connected
            </span>
          </Card>
          <GroupTitle>Connection</GroupTitle>
          <Card className="divide-y divide-white/8 px-4 py-1">
            {DETAILS.map(([label, value]) => (
              <div
                key={label}
                className="flex justify-between gap-4 py-2.5 text-[13px]"
              >
                <span>{label}</span>
                <span className="text-right text-muted-foreground">
                  {value}
                </span>
              </div>
            ))}
          </Card>
        </div>
      )}
    </>
  )
}
