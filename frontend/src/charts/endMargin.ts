/** The space a chart from edge to edge keeps free at the right, so its last point stands at the page's own margin. */
export const endMargin = (width: number) => Math.max(18, Math.min(40, width * 0.04)) + Math.max(0, (width - 1280) / 2);
