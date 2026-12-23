import { TelloraWindow } from "@/components/demo/tellora-window"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"

export function Demo() {
  return (
    <Section id="demo" className="border-t border-line bg-ink-2">
      <SectionHeading
        id="demo"
        align="center"
        title={
          <>
            Your phone.
            <br />
            Right where you need it.
          </>
        }
      >
        This is what Tellora looks like on your Mac. Answer the call, reply to
        Priya, copy the code.
      </SectionHeading>
      <Reveal className="mt-14 sm:mt-16">
        <TelloraWindow
          initialSection="Notifications"
          className="mx-auto h-[660px] max-w-[1060px] rounded-[20px] shadow-[0_60px_140px_-50px_rgb(110_66_230/0.6)]"
        />
        <p className="mt-6 text-center text-sm text-muted-foreground">
          An interactive demo with sample data. It isn't connected to a real
          phone.
        </p>
      </Reveal>
    </Section>
  )
}
