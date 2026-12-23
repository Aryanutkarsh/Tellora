import type { SampleApp } from "@/components/mockups/atoms"

export const SECTIONS = [
  "Overview",
  "Notifications",
  "CallBridge",
  "Devices",
  "Clipboard",
  "File Transfer",
  "Settings",
] as const

export type DemoSection = (typeof SECTIONS)[number]

export type CallState = "ringing" | "active" | "none"

export type SampleNotification = {
  id: string
  app: SampleApp
  time: string
  title: string
  text: string
  canReply?: boolean
  code?: string
}

export const NOTIFICATIONS: SampleNotification[] = [
  {
    id: "priya",
    app: "Messages",
    time: "now",
    title: "Priya",
    text: "Are we still on for 7? I can book the table.",
    canReply: true,
  },
  {
    id: "code",
    app: "Sign-in",
    time: "1 min ago",
    title: "Verification code",
    text: "482913 is your one-time code. Don't share it.",
    code: "482913",
  },
  {
    id: "parcel",
    app: "Parcels",
    time: "12 min ago",
    title: "Out for delivery",
    text: "Your parcel arrives today between 2 and 4 pm.",
  },
  {
    id: "standup",
    app: "Calendar",
    time: "26 min ago",
    title: "Design review",
    text: "Tomorrow at 10:30, Room 4",
  },
]
