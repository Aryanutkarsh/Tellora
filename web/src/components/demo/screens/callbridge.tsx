import { useEffect, useState } from "react"
import { Phone } from "lucide-react"
import { Avatar, CallButton, MacButton } from "@/components/mockups/atoms"
import { cn } from "@/lib/utils"
import type { CallState } from "../data"
import { Card, GroupTitle, ScreenHeader, Status } from "../parts"

type HistoryEntry = { id: number; name: string; detail: string; time: string }

const HISTORY: HistoryEntry[] = [
  { id: 1, name: "Mom", detail: "Incoming · 6:12", time: "8:55" },
  { id: 2, name: "Arjun", detail: "Missed", time: "8:20" },
  { id: 3, name: "Dentist", detail: "Outgoing · 1:47", time: "Yesterday" },
]

const clock = (seconds: number) =>
  `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`

export function CallBridgeScreen({
  call,
  onCallChange: setCall,
}: {
  call: CallState
  onCallChange: (call: CallState) => void
}) {
  const [seconds, setSeconds] = useState(0)
  const [history, setHistory] = useState(HISTORY)

  useEffect(() => {
    if (call !== "active") return
    const timer = setInterval(() => setSeconds((s) => s + 1), 1000)
    return () => clearInterval(timer)
  }, [call])

  const finish = (detail: string) => {
    setCall("none")
    setHistory((list) =>
      [{ id: Date.now(), name: "Priya", detail, time: "9:41" }, ...list].slice(
        0,
        4
      )
    )
  }

  return (
    <>
      <ScreenHeader
        title="CallBridge"
        subtitle="See and control your phone's cellular calls. Audio stays on the phone."
      />
      {call === "none" ? (
        <Card className="mt-5 flex min-h-[92px] animate-screen-in items-center gap-3 p-4">
          <Phone className="size-5 text-muted-foreground" />
          <p className="flex-1 text-sm text-muted-foreground">
            No call in progress.
          </p>
          <MacButton
            onClick={() => {
              setSeconds(0)
              setCall("ringing")
            }}
          >
            Simulate a call
          </MacButton>
        </Card>
      ) : (
        <Card className="mt-5 flex min-h-[92px] items-center gap-4 p-4">
          <span className="relative">
            {call === "ringing" && (
              <span className="absolute inset-0 animate-ring-out rounded-full bg-green/50" />
            )}
            <Avatar name="Priya" className="relative size-14 text-2xl" />
          </span>
          <div className="min-w-0 flex-1">
            <p className="text-lg font-bold">Priya</p>
            <p className="truncate text-[13px] text-muted-foreground">
              Mobile · SIM call
            </p>
            <p
              className={cn(
                "text-[13px] tabular-nums",
                call === "active" ? "text-green" : "text-muted-foreground"
              )}
            >
              {call === "active" ? clock(seconds) : "Ringing"}
            </p>
          </div>
          {call === "ringing" ? (
            <>
              <CallButton kind="decline" onClick={() => finish("Declined")} />
              <CallButton kind="answer" onClick={() => setCall("active")} />
            </>
          ) : (
            <CallButton
              kind="end"
              onClick={() => finish(`Incoming · ${clock(seconds)}`)}
            />
          )}
        </Card>
      )}
      <GroupTitle>Recent</GroupTitle>
      <Card className="divide-y divide-white/8 px-3 py-1">
        {history.map((entry) => (
          <div key={entry.id} className="flex items-center gap-3 py-2">
            <Avatar name={entry.name} className="size-8 text-sm" />
            <div className="min-w-0 flex-1">
              <p
                className={cn(
                  "text-sm",
                  entry.detail === "Missed" && "text-red"
                )}
              >
                {entry.name}
              </p>
              <p className="text-xs text-muted-foreground tabular-nums">
                {entry.detail}
              </p>
            </div>
            <span className="text-xs text-muted-foreground tabular-nums">
              {entry.time}
            </span>
          </div>
        ))}
      </Card>
      <Status>
        {call === "active"
          ? "Sample call answered"
          : call === "none"
            ? "Sample call ended"
            : ""}
      </Status>
    </>
  )
}
