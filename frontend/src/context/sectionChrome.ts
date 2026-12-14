import { createContext, useContext, type ReactNode } from 'react';

/**
 * Set by the dashboard's WidgetFrame around a widget, so the SectionCard inside renders as a widget: the edit
 * controls in its header and, in a grid cell, the full cell height with a scrolling body. Outside the dashboard there
 * is no chrome and SectionCard renders the plain card.
 */
export interface SectionChrome {
    /** Fill a grid cell of fixed height (lg/sm); false in the phone stack, where widgets keep their natural height. */
    fill: boolean;
    /** Edit-mode controls for the header: the drag handle (or ↑/↓) before the title, settings and remove after. */
    controls: { start: ReactNode; end: ReactNode } | null;
}

export const SectionChromeContext = createContext<SectionChrome | null>(null);

export const useSectionChrome = (): SectionChrome | null => useContext(SectionChromeContext);
