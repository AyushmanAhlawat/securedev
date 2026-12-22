// The one way the app talks to the backend. Same origin only ("/api/..."): in development Vite forwards /api to the
// backend, so the session cookie (HttpOnly, never readable here) goes along without CORS. No token is ever stored.

/** The backend's error body: { status, error, message, path } (GlobalApiExceptionHandler). */
export type ApiErrorBody = { status?: number; error?: string; message?: string; path?: string };

export class ApiError extends Error {
  readonly status: number;
  readonly error: string;
  readonly path?: string;
  /** SecureDev's own errors always carry a message; Spring Security's built-in rejections do not. */
  readonly fromSecureDev: boolean;

  constructor(status: number, body: ApiErrorBody | null, fallbackMessage: string) {
    super(body?.message || fallbackMessage);
    this.name = "ApiError";
    this.status = status;
    this.error = body?.error ?? "";
    this.path = body?.path;
    this.fromSecureDev = Boolean(body?.message);
  }

  /** The endpoint does not exist (yet): e.g. the O2 sign-in API before the backend ships it. */
  get isNotAvailable() {
    return this.status === 404 || this.status === 405 || this.status === 501;
  }
}

/** The backend could not be reached at all (server down, proxy error). */
export class NetworkError extends Error {
  constructor() {
    super("SecureDev could not be reached. Check your connection and try again.");
    this.name = "NetworkError";
  }
}

const UNSAFE_METHODS = new Set(["POST", "PUT", "PATCH", "DELETE"]);
const XSRF_COOKIE = "XSRF-TOKEN";
const XSRF_HEADER = "X-XSRF-TOKEN";

/** Spring's cookie-to-header CSRF (turned on in O2): the readable XSRF-TOKEN cookie, echoed on writes. */
function xsrfToken(): string | undefined {
  const cookie = document.cookie.split("; ").find((entry) => entry.startsWith(`${XSRF_COOKIE}=`));
  return cookie ? decodeURIComponent(cookie.slice(XSRF_COOKIE.length + 1)) : undefined;
}

type RequestOptions = { method?: string; body?: unknown; signal?: AbortSignal };

export async function apiRequest<T>(path: string, { method = "GET", body, signal }: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  const token = UNSAFE_METHODS.has(method) ? xsrfToken() : undefined;
  if (token) headers[XSRF_HEADER] = token;

  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      credentials: "include",
      signal,
    });
  } catch (failure) {
    if (failure instanceof DOMException && failure.name === "AbortError") throw failure;
    throw new NetworkError();
  }

  if (!response.ok) {
    const errorBody = await response.json().catch(() => null) as ApiErrorBody | null;
    throw new ApiError(response.status, errorBody, `Request failed (${response.status})`);
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export const api = {
  get: <T>(path: string, signal?: AbortSignal) => apiRequest<T>(path, { signal }),
  post: <T>(path: string, body?: unknown) => apiRequest<T>(path, { method: "POST", body }),
  put: <T>(path: string, body?: unknown) => apiRequest<T>(path, { method: "PUT", body }),
  delete: <T>(path: string) => apiRequest<T>(path, { method: "DELETE" }),
};
