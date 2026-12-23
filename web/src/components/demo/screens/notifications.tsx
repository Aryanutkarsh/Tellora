import { useState } from "react"
import { Bell, Check, Copy, Reply, X } from "lucide-react"
import { AppIcon, MacButton } from "@/components/mockups/atoms"
import type { SampleNotification } from "../data"
import { Card, ScreenHeader, Status } from "../parts"

function NotificationCard({
  item,
  onDismiss,
}: {
  item: SampleNotification
  onDismiss: () => void
}) {
  const [replying, setReplying] = useState(false)
  const [draft, setDraft] = useState("")
  const [sent, setSent] = useState<string>()
  const [copied, setCopied] = useState(false)

  return (
    <Card className="group flex gap-3 p-3.5">
      <AppIcon app={item.app} />
      <div className="min-w-0 flex-1">
        <p className="text-xs text-muted-foreground">
          {item.app} · {item.time}
        </p>
        <p className="mt-0.5 text-[15px] font-semibold">{item.title}</p>
        <p className="text-sm text-foreground/75">{item.text}</p>
        {sent && (
          <p className="mt-2 flex items-center gap-1.5 text-sm text-green">
            <Check className="size-3.5 shrink-0" />
            <span className="min-w-0 truncate">You: {sent}</span>
          </p>
        )}
        {replying ? (
          <form
            className="mt-2.5 flex gap-2"
            onSubmit={(event) => {
              event.preventDefault()
              if (!draft.trim()) return
              setSent(draft.trim())
              setDraft("")
              setReplying(false)
            }}
          >
            <input
              autoFocus
              value={draft}
              onChange={(event) => setDraft(event.target.value)}
              placeholder="Reply"
              aria-label={`Reply to ${item.title}`}
              className="h-7 min-w-0 flex-1 rounded-[7px] border border-white/15 bg-black/30 px-2.5 text-base outline-none focus:border-violet sm:text-[13px]"
            />
            <MacButton type="submit" tone="primary" disabled={!draft.trim()}>
              Send
            </MacButton>
            <MacButton tone="quiet" onClick={() => setReplying(false)}>
              Cancel
            </MacButton>
          </form>
        ) : (
          <div className="mt-2.5 flex flex-wrap gap-1.5">
            {item.code && (
              <MacButton tone="primary" onClick={() => setCopied(true)}>
                {copied ? <Check /> : <Copy />}
                {copied ? "Copied" : "Copy Code"}
              </MacButton>
            )}
            {item.canReply && (
              <MacButton onClick={() => setReplying(true)}>
                <Reply />
                Reply
              </MacButton>
            )}
            <MacButton onClick={onDismiss}>
              <X />
              Dismiss
            </MacButton>
          </div>
        )}
      </div>
      <Status>
        {sent ? "Sample reply sent" : copied ? "Sample code copied" : ""}
      </Status>
    </Card>
  )
}

export function NotificationsScreen({
  items,
  onDismiss,
  onClear,
  onReset,
}: {
  items: SampleNotification[]
  onDismiss: (id: string) => void
  onClear: () => void
  onReset: () => void
}) {
  return (
    <>
      <ScreenHeader
        title="Notifications"
        subtitle={items.length ? `${items.length} on your phone` : "None"}
        action={
          <MacButton onClick={onClear} disabled={!items.length}>
            Clear All
          </MacButton>
        }
      />
      {items.length ? (
        <div className="mt-5 grid gap-2.5">
          {items.map((item) => (
            <NotificationCard
              key={item.id}
              item={item}
              onDismiss={() => onDismiss(item.id)}
            />
          ))}
        </div>
      ) : (
        <div className="grid animate-screen-in place-items-center py-24 text-center">
          <Bell className="size-9 text-muted-foreground" strokeWidth={1.3} />
          <p className="mt-3 text-lg font-semibold">No notifications</p>
          <p className="mb-4 text-sm text-muted-foreground">
            You're all caught up.
          </p>
          <MacButton onClick={onReset}>Bring the samples back</MacButton>
        </div>
      )}
    </>
  )
}
