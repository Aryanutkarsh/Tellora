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
    <Section id="faq" className="border-t border-line">
      <div className="grid gap-12 lg:grid-cols-[4fr_8fr] lg:gap-16">
        <SectionHeading
          id="faq"
          title="Good questions."
          className="lg:sticky lg:top-28 lg:self-start"
        />
        <Reveal>
          <Accordion defaultValue={[FAQ[0].question]}>
            {FAQ.map((item) => (
              <AccordionItem
                key={item.question}
                value={item.question}
                className="border-line"
              >
                <AccordionTrigger className="items-center gap-6 py-5 text-lg tracking-[-0.01em] hover:text-violet-soft hover:no-underline">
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
