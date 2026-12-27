/** An answer with the part that a person wants to read. */
export interface Excerpt {
  before: string;
  /** As it was sent, for example with escaped quotes. */
  marked: string;
  after: string;
  /** The same for people, and cut if it is long. */
  message: string;
}

const LONGEST = 200;
const FIELDS = ['message', 'detail', 'error_description', 'error', 'title'];

/**
 * Finds the message in the beginning of an answer. The end may be missing, so it cannot be parsed as JSON.
 *
 * @returns null if there is nothing to show
 */
export function findMessage(text: string): Excerpt | null {
  for (const field of FIELDS) {
    const found = new RegExp(`"${field}"\\s*:\\s*"((?:[^"\\\\]|\\\\.)+)"`).exec(text);
    if (found?.[1]) {
      const marked = found[1];
      const start = found.index + found[0].length - marked.length - 1;
      return {
        before: text.slice(0, start),
        marked,
        after: text.slice(start + marked.length),
        message: short(unescaped(marked).replace(/^ERROR: /, '')),
      };
    }
  }
  // A page for browsers says nothing in its first line.
  const line = /^\s*[<{[]/.test(text) ? null : /\S.*/.exec(text);
  if (!line) return null;
  const marked = line[0].trimEnd();
  return {
    before: text.slice(0, line.index),
    marked,
    after: text.slice(line.index + marked.length),
    message: short(marked),
  };
}

const short = (text: string) => (text.length > LONGEST ? `${text.slice(0, LONGEST).trimEnd()}…` : text);

function unescaped(text: string): string {
  try {
    return JSON.parse(`"${text}"`) as string;
  } catch {
    return text;
  }
}
