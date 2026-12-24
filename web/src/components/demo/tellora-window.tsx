import { useState, type ReactNode } from "react"
import { Tabs } from "@base-ui/react/tabs"
import {
  Bell,
  ClipboardList,
  Folder,
  LayoutGrid,
  MonitorSmartphone,
  Phone,
  Settings,
  type LucideIcon,
} from "lucide-react"
import { cn } from "@/lib/utils"
import {
  NOTIFICATIONS,
  SECTIONS,
  type CallState,
  type DemoSection,
  type SampleNotification,
} from "./data"
import { CallBridgeScreen } from "./screens/callbridge"
import { ClipboardScreen } from "./screens/clipboard"
import { DevicesScreen } from "./screens/devices"
import { FilesScreen } from "./screens/files"
import { NotificationsScreen } from "./screens/notifications"
import { OverviewScreen } from "./screens/overview"
import { SettingsScreen } from "./screens/settings"

const ICONS: Record<DemoSection, LucideIcon> = {
  Overview: LayoutGrid,
  Notifications: Bell,
  CallBridge: Phone,
  Devices: MonitorSmartphone,
  Clipboard: ClipboardList,
  "File Transfer": Folder,
  Settings: Settings,
}

function WindowFrame({
  children,
  className,
}: {
  children: ReactNode
  className?: string
}) {
  return (
    <div
      className={cn(
        "app-ui @container overflow-hidden rounded-[16px] border border-white/14 bg-[#15111f] text-left",
        className
      )}
    >
      {children}
    </div>
  )
}

/** Tellora's Mac window: the sidebar and all seven screens, with sample data. */
export function TelloraWindow({
  className,
  initialSection = "Overview",
  notifications: controlled,
}: {
  className?: string
  initialSection?: DemoSection
  /** Fixes the notifications shown, for the non-interactive hero. */
  notifications?: SampleNotification[]
}) {
  const [section, setSection] = useState<DemoSection>(initialSection)
  const [call, setCall] = useState<CallState>(controlled ? "none" : "ringing")
  const [own, setOwn] = useState(NOTIFICATIONS)
  const items = controlled ?? own

  const screens: Record<DemoSection, ReactNode> = {
    Overview: (
      <OverviewScreen
        notificationCount={items.length}
        latestApp={items[0]?.app}
        call={call}
        onNavigate={setSection}
      />
    ),
    Notifications: (
      <NotificationsScreen
        items={items}
        onDismiss={(id) => setOwn((list) => list.filter((n) => n.id !== id))}
        onClear={() => setOwn([])}
        onReset={() => setOwn(NOTIFICATIONS)}
      />
    ),
    CallBridge: <CallBridgeScreen call={call} onCallChange={setCall} />,
    Devices: <DevicesScreen />,
    Clipboard: <ClipboardScreen />,
    "File Transfer": <FilesScreen active={section === "File Transfer"} />,
    Settings: <SettingsScreen />,
  }

  return (
    <WindowFrame className={className}>
      <Tabs.Root
        value={section}
        onValueChange={(value) => setSection(value as DemoSection)}
        orientation="vertical"
        className="flex h-full flex-col @2xl:flex-row"
      >
        <div className="max-@2xl:border-b flex shrink-0 flex-col border-white/8 bg-[#1b162a] @2xl:w-[196px] @2xl:border-r">
          <div className="flex gap-2 px-4 pt-4 pb-2" aria-hidden="true">
            <span className="size-3 rounded-full bg-[#ff5f57]" />
            <span className="size-3 rounded-full bg-[#febc2e]" />
            <span className="size-3 rounded-full bg-[#28c840]" />
          </div>
          <Tabs.List
            aria-label="Tellora screens"
            className="relative flex [scrollbar-width:none] gap-0.5 overflow-x-auto p-2 @2xl:flex-col @2xl:px-2.5"
          >
            <Tabs.Indicator className="absolute top-0 left-0 h-(--active-tab-height) w-(--active-tab-width) translate-x-(--active-tab-left) translate-y-(--active-tab-top) rounded-[8px] bg-violet/30 transition-all duration-300 ease-out" />
            {SECTIONS.map((name) => {
              const Icon = ICONS[name]
              return (
                <Tabs.Tab
                  key={name}
                  value={name}
                  className="relative flex h-9 shrink-0 items-center gap-2 rounded-[8px] px-3 text-[13px] whitespace-nowrap text-foreground/75 focus-ring outline-offset-[-2px]! transition-colors hover:text-foreground @2xl:h-8 @2xl:px-2.5 data-active:font-medium data-active:text-foreground"
                >
                  <Icon className="size-4 text-violet-soft" />
                  {name}
                  {name === "Notifications" && items.length > 0 && (
                    <span className="ml-auto pl-1 text-xs text-muted-foreground tabular-nums">
                      {items.length}
                    </span>
                  )}
                </Tabs.Tab>
              )
            })}
          </Tabs.List>
          <div className="mt-auto hidden p-3 @2xl:block">
            <div className="flex items-center gap-2.5 rounded-[10px] bg-white/[0.06] px-3 py-2">
              <span className="size-2 rounded-full bg-green" />
              <div>
                <p className="text-[13px] font-medium">Galaxy S24</p>
                <p className="text-[11px] text-muted-foreground">Connected</p>
              </div>
            </div>
          </div>
        </div>
        {SECTIONS.map((name) => (
          <Tabs.Panel
            key={name}
            value={name}
            keepMounted
            className="@container min-h-0 min-w-0 flex-1 animate-screen-in [scrollbar-width:thin] [scrollbar-color:rgb(255_255_255/0.2)_transparent] overflow-y-auto overscroll-auto p-5 outline-none focus-visible:ring-2 focus-visible:ring-violet-soft focus-visible:ring-inset @2xl:p-7"
          >
            {screens[name]}
          </Tabs.Panel>
        ))}
      </Tabs.Root>
    </WindowFrame>
  )
}
