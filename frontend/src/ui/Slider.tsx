import type { ReactNode } from 'react';
import { Slider as Base } from '@base-ui/react/slider';

interface Props {
    label: string;
    /** The value as text, next to the label. */
    text: ReactNode;
    value: number;
    min: number;
    max: number;
    step: number;
    onChange: (value: number) => void;
    /** While amounts are hidden: neither the position nor the value read aloud may tell it. */
    concealed?: boolean;
}

export function Slider({ label, text, value, min, max, step, onChange, concealed }: Props) {
    return (
        <Base.Root disabled={concealed} value={concealed ? min : Math.min(max, Math.max(min, value))} min={min} max={max} step={step} onValueChange={next => onChange(next as number)}>
            <div className="flex items-baseline justify-between gap-3">
                <Base.Label className="text-[0.9375rem] font-medium">{label}</Base.Label>
                <span className="num font-semibold">{text}</span>
            </div>
            <Base.Control className="flex h-11 w-full touch-none items-center select-none">
                <Base.Track className="h-1.5 w-full rounded-full bg-fill-2">
                    <Base.Indicator className="rounded-full bg-ink" />
                    <Base.Thumb className="size-6 rounded-full border-[3px] border-bg bg-ink shadow-[0_0_0_1px_var(--line),0_2px_6px_rgb(0_0_0/0.2)] has-focus-visible:outline-[2.5px] has-focus-visible:outline-offset-2 has-focus-visible:outline-(--focus)" />
                </Base.Track>
            </Base.Control>
        </Base.Root>
    );
}
