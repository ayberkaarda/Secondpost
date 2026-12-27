/** Times are shown in UTC, like everything that the service logs. */

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

export const SECOND = 1000;
export const MINUTE = 60 * SECOND;
export const HOUR = 60 * MINUTE;
export const DAY = 24 * HOUR;

/** What the API sends, or milliseconds. */
export type Instant = string | number;

const two = (number: number) => String(number).padStart(2, '0');

/** 14:31:48 */
export function clock(at: Instant): string {
  const date = new Date(at);
  return `${hourAndMinute(at)}:${two(date.getUTCSeconds())}`;
}

/** 14:31 */
export function hourAndMinute(at: Instant): string {
  const date = new Date(at);
  return `${two(date.getUTCHours())}:${two(date.getUTCMinutes())}`;
}

/** 13 Dec */
export function day(at: Instant): string {
  const date = new Date(at);
  return `${date.getUTCDate()} ${MONTHS[date.getUTCMonth()] ?? ''}`;
}

/** 13 Dec 14:32 */
export const dayAndMinute = (at: Instant) => `${day(at)} ${hourAndMinute(at)}`;

/** 13 Dec, 18:47:09 */
export const dayAndClock = (at: Instant) => `${day(at)}, ${clock(at)}`;

/** The time alone if it is on the day of the other one, and otherwise with its day. */
export const clockNear = (at: Instant, other: Instant) =>
  midnight(at) === midnight(other) ? clock(at) : dayAndClock(at);

/** The parts of a duration that are not zero, for example 4 h 21 min 8 s. */
function parts(millis: number): string[] {
  const seconds = Math.max(0, Math.round(millis / SECOND));
  const units: [number, string][] = [
    [Math.floor(seconds / 86_400), 'd'],
    [Math.floor(seconds / 3600) % 24, 'h'],
    [Math.floor(seconds / 60) % 60, 'min'],
    [seconds % 60, 's'],
  ];
  return units.filter(([count]) => count > 0).map(([count, unit]) => `${count} ${unit}`);
}

/** 4 h 21 min 8 s */
export const exactly = (millis: number) => parts(millis).join(' ') || '0 s';

/** 4 h 21 min: without seconds as soon as there are minutes, and without minutes as soon as there are days. */
export function roughly(millis: number): string {
  const unit = millis >= DAY ? HOUR : millis >= MINUTE ? MINUTE : SECOND;
  return exactly(Math.floor(millis / unit) * unit);
}

/** The beginning of the day. */
export const midnight = (at: Instant) => new Date(at).setUTCHours(0, 0, 0, 0);

export const startOfMinute = (at: Instant) => Math.floor(new Date(at).getTime() / MINUTE) * MINUTE;
