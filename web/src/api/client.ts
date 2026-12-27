import createClient from 'openapi-fetch';
import { key, signOut } from '../session';
import { heard, trouble } from './connection';
import type { components, paths } from './schema';

export type Schemas = components['schemas'];
export type Me = Schemas['Me'];
export type Endpoint = Schemas['Endpoint'];
export type Delivery = Schemas['Delivery'];
export type DeliveryDetail = Schemas['DeliveryDetail'];
export type DeliveryState = Delivery['state'];
export type Attempt = Schemas['Attempt'];
export type EndpointActivity = Schemas['EndpointActivity'];
export type HourActivity = Schemas['HourActivity'];
export type Secret = Schemas['SecretView'];

/** The service refused the request, so nothing was changed. `code` is stable, `message` is for people. */
export class Refused extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

/** Nobody knows whether the request was carried out: no answer arrived, or the service failed on the way. */
export class NoAnswer extends Error {
  constructor() {
    super('The service does not answer.');
  }
}

export const api = createClient<paths>({
  baseUrl: window.location.origin,
  fetch: (request) => fetch(request, { signal: AbortSignal.timeout(30_000) }),
});

api.use({
  onRequest({ request }) {
    // Signing in tries a key that is not the one of the session yet.
    if (!request.headers.has('Authorization')) request.headers.set('Authorization', bearer(key.value ?? ''));
    return request;
  },
  onResponse({ request, response }) {
    // A late answer to a key that is not in use any more must not end the new session.
    const isOurs = request.headers.get('Authorization') === bearer(key.value ?? '');
    if (response.status === 401 && isOurs) signOut(true);
  },
});

export const bearer = (someKey: string) => `Bearer ${someKey}`;

interface Result<T> {
  data?: T;
  error?: unknown;
  response: Response;
}

/** Waits for the answer, or throws {@link Refused} or {@link NoAnswer}. */
export async function answer<T>(call: Promise<Result<T>>): Promise<T> {
  let result: Result<T>;
  try {
    result = await call;
  } catch (error) {
    // fetch reports a network problem as a TypeError, and a body that is no JSON is a SyntaxError.
    if (error instanceof TypeError || error instanceof SyntaxError || error instanceof DOMException) {
      throw failed(new NoAnswer());
    }
    throw error;
  }
  const { response, data, error } = result;
  if (response.ok) {
    heard(response);
    return data as T;
  }
  if (response.status >= 500) throw failed(new NoAnswer());
  const refusal = refused(response, error);
  // Any other refusal is an answer, and belongs to whoever asked.
  throw response.status === 429 ? failed(refusal) : refusal;
}

function failed<E extends Error>(error: E): E {
  trouble.value = error.message;
  return error;
}

function refused(response: Response, body: unknown): Refused {
  const problem = (typeof body === 'object' && body !== null ? body : {}) as Partial<Schemas['Problem']>;
  if (response.status === 429) {
    const seconds = Number(response.headers.get('Retry-After') ?? 1);
    return new Refused(429, 'too_many_requests', `Too many requests. Try again in ${seconds} s.`);
  }
  return new Refused(
    response.status,
    problem.code ?? 'unknown',
    problem.detail ?? `The request was refused (${response.status}).`,
  );
}
