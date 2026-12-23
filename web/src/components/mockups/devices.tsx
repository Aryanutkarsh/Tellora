import type { ReactNode } from "react"
import { Wifi } from "lucide-react"
import { cn } from "@/lib/utils"
import { PhoneStatusBar } from "./atoms"

/** A MacBook seen from the front, 900 × 600. */
export function MacBook({
  children,
  className,
}: {
  children: ReactNode
  className?: string
}) {
  return (
    <div className={cn("relative w-[900px]", className)}>
      <div className="mx-[26px] rounded-[24px] border border-white/16 bg-[#0b0a11] p-[11px] pb-[13px] shadow-[0_50px_120px_-40px_rgb(75_43_189/0.75)]">
        <div className="relative h-[526px] overflow-hidden rounded-[14px] bg-[linear-gradient(160deg,#2b1c63_0%,#150f2e_48%,#0d0a1b_100%)]">
          <div className="flex h-7 items-center justify-between bg-black/25 px-4 text-xs text-white/85">
            <span className="flex gap-4">
              <span className="font-semibold">Tellora</span>
              <span>File</span>
              <span>Edit</span>
              <span>View</span>
              <span>Window</span>
            </span>
            <span className="flex items-center gap-3.5 tabular-nums">
              <img src="/icon.png" alt="" className="size-[18px]" />
              <Wifi className="size-3.5" />
              <span>Wed 9:41</span>
            </span>
          </div>
          {children}
        </div>
      </div>
      <div className="relative h-[17px] rounded-t-[3px] rounded-b-[16px] border-t border-white/25 bg-[linear-gradient(#3a3649,#1b1924_70%,#100e17)]">
        <span className="absolute top-0 left-1/2 h-[7px] w-[132px] -translate-x-1/2 rounded-b-[8px] bg-[#0f0d16]" />
      </div>
    </div>
  )
}

/** An Android phone, 238 × 500. */
export function AndroidPhone({
  children,
  className,
}: {
  children: ReactNode
  className?: string
}) {
  return (
    <div
      className={cn(
        "relative h-[500px] w-[238px] rounded-[40px] border border-white/22 bg-[#0b0a11] p-[7px] shadow-[0_40px_90px_-30px_rgb(75_43_189/0.8)]",
        className
      )}
    >
      <span className="absolute top-[118px] -right-[3px] h-14 w-[3px] rounded-r bg-[#3a3649]" />
      <div className="relative flex h-full flex-col overflow-hidden rounded-[33px] bg-[linear-gradient(200deg,#382375_0%,#1a1238_42%,#0f0b20_100%)] px-3 pt-3">
        <span className="absolute top-3 left-1/2 size-[11px] -translate-x-1/2 rounded-full bg-black" />
        <PhoneStatusBar className="px-2" />
        {children}
        <span className="absolute bottom-2 left-1/2 h-1 w-20 -translate-x-1/2 rounded-full bg-white/50" />
      </div>
    </div>
  )
}
