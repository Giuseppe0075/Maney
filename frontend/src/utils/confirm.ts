/** Matches what the user typed against the confirmation word, ignoring case and surrounding spaces. */
export function confirmsDeletion(typed: string, word: string): boolean {
    return typed.trim().toLocaleUpperCase() === word.toLocaleUpperCase();
}
