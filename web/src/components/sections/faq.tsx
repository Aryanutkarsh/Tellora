import {
  Accordion,
  AccordionContent,
  AccordionItem,
  AccordionTrigger,
} from "@/components/ui/accordion"
import { Reveal } from "@/components/site/reveal"
import { Section, SectionHeading } from "@/components/site/section"
import { FAQ } from "@/content/faq"

export function Faq() {
  return (
    <Section id="faq" tone="lilac">
      <div className="grid gap-12 lg:grid-cols-[4fr_8fr] lg:gap-16">
        <SectionHeading
          id="faq"
          lines={["Good", "questions."]}
          className="lg:sticky lg:top-28 lg:self-start"
        />
        <Reveal>
          <Accordion defaultValue={[FAQ[0].question]}>
            {FAQ.map((item) => (
              <AccordionItem
                key={item.question}
                value={item.question}
                className="mb-2.5 rounded-[24px] border-0! bg-white/55 px-5 transition-colors duration-300 has-[[aria-expanded=true]]:bg-white sm:px-7"
              >
                <AccordionTrigger className="items-center gap-6 py-5 font-heading text-xl font-bold tracking-[-0.015em] hover:no-underline">
                  {item.question}
                </AccordionTrigger>
                <AccordionContent className="max-w-[62ch] pb-6 text-base leading-relaxed text-pretty text-muted-foreground">
                  {item.answer}
                </AccordionContent>
              </AccordionItem>
            ))}
          </Accordion>
        </Reveal>
      </div>
    </Section>
  )
}
