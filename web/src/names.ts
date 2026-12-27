import { useEndpoints } from './api/queries';

/** What people call an endpoint: its host, or more of the address if there are several on that host. */
export function nameOf(url: string, all: string[]): string {
  const { hostname, host, pathname, search } = new URL(url);
  const isAlone = all.every((other) => other === url || new URL(other).hostname !== hostname);
  return isAlone ? hostname : `${host}${pathname}${search}`;
}

export function useNames() {
  const { data: endpoints } = useEndpoints();
  return (url: string) =>
    nameOf(
      url,
      (endpoints.value ?? []).map((endpoint) => endpoint.url),
    );
}
