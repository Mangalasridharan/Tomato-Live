import type { ApiResponse } from "@/types/auth";
import { isTokenExpired } from "@/lib/auth/jwt";
import { clearSession, getStoredToken } from "@/lib/auth/session";

const RAW_BASE_URL = process.env.NEXT_PUBLIC_API_BASE_URL ?? "";
const API_BASE_URL = RAW_BASE_URL.replace(/\/+$/, "");

export class ApiError extends Error {
  readonly status: number;
  readonly code: "HTTP" | "NETWORK" | "TIMEOUT" | "AUTH_EXPIRED" | "CONFIG";
  readonly details?: unknown;

  constructor(
    message: string,
    options: {
      status?: number;
      code?: "HTTP" | "NETWORK" | "TIMEOUT" | "AUTH_EXPIRED" | "CONFIG";
      details?: unknown;
    } = {}
  ) {
    super(message);
    this.name = "ApiError";
    this.status = options.status ?? 0;
    this.code = options.code ?? "HTTP";
    this.details = options.details;
  }
}

export interface RequestOptions extends Omit<RequestInit, "body"> {
  body?: unknown;
  /**
   * When true, attaches the stored Bearer JWT and rejects expired tokens before sending.
   */
  auth?: boolean;
  /**
   * Request timeout in milliseconds (default 15000).
   */
  timeoutMs?: number;
}

export type UnauthorizedHandler = () => void;

let unauthorizedHandler: UnauthorizedHandler | null = null;

export function registerUnauthorizedHandler(
  handler: UnauthorizedHandler | null
): void {
  unauthorizedHandler = handler;
}

export function triggerUnauthorized(): void {
  clearSession();
  unauthorizedHandler?.();
}

export function buildApiUrl(path: string): string {
  const normalizedPath = path.startsWith("/") ? path : `/${path}`;
  return `${API_BASE_URL}${normalizedPath}`;
}

export function getValidAuthToken(): string {
  const token = getStoredToken();
  if (!token || isTokenExpired(token)) {
    triggerUnauthorized();
    throw new ApiError("Your session has expired. Please sign in again.", {
      status: 401,
      code: "AUTH_EXPIRED",
    });
  }
  return token;
}

function isApiResponse<T>(value: unknown): value is ApiResponse<T> {
  return (
    typeof value === "object" &&
    value !== null &&
    "success" in value &&
    typeof (value as ApiResponse<T>).success === "boolean" &&
    "message" in value
  );
}

function isErrorObject(value: unknown): value is { error: string } {
  return (
    typeof value === "object" &&
    value !== null &&
    "error" in value &&
    typeof (value as { error: unknown }).error === "string" &&
    (value as { error: string }).error.trim().length > 0
  );
}

function defaultStatusMessage(status: number): string {
  switch (status) {
    case 400:
      return "Please check your details and try again.";
    case 401:
      return "Authentication required. Please sign in again.";
    case 403:
      return "Your account does not have permission to complete this action.";
    case 404:
      return "The requested resource was not found.";
    case 409:
      return "This request conflicts with the current state.";
    case 503:
      return "This service is temporarily unavailable. Please try again later.";
    default:
      return status >= 500
        ? "Our server ran into an issue. Please try again shortly."
        : "Something went wrong. Please try again.";
  }
}

export function extractErrorMessage(payload: unknown, status: number): string {
  if (isApiResponse(payload) && payload.message) {
    return payload.message;
  }
  if (isErrorObject(payload)) {
    return payload.error;
  }
  return defaultStatusMessage(status);
}

async function performFetch(
  path: string,
  options: RequestOptions
): Promise<{ response: Response; payload: unknown }> {
  const {
    body,
    auth = false,
    headers: customHeaders,
    timeoutMs = 15000,
    ...rest
  } = options;

  const headers = new Headers(customHeaders);
  if (!headers.has("Accept")) {
    headers.set("Accept", "application/json");
  }
  if (body !== undefined && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  if (auth) {
    const token = getValidAuthToken();
    headers.set("Authorization", `Bearer ${token}`);
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);

  let response: Response;
  try {
    response = await fetch(buildApiUrl(path), {
      ...rest,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal: controller.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError") {
      throw new ApiError(
        "The request timed out. Please check your connection and try again.",
        { code: "TIMEOUT" }
      );
    }
    throw new ApiError(
      "Unable to reach the server. Please verify the API is running and accessible.",
      { code: "NETWORK", details: error }
    );
  } finally {
    clearTimeout(timer);
  }

  let payload: unknown = null;
  const contentType = response.headers.get("content-type") ?? "";
  if (contentType.includes("application/json")) {
    try {
      payload = await response.json();
    } catch {
      payload = null;
    }
  } else {
    try {
      const text = await response.text();
      if (text) {
        payload = { message: text };
      }
    } catch {
      payload = null;
    }
  }

  if (!response.ok) {
    if (response.status === 401 && auth) {
      triggerUnauthorized();
    }

    throw new ApiError(extractErrorMessage(payload, response.status), {
      status: response.status,
      code: response.status === 401 && auth ? "AUTH_EXPIRED" : "HTTP",
      details: isApiResponse(payload) ? payload.data : payload,
    });
  }

  return { response, payload };
}

/**
 * For endpoints wrapped in ApiResponse<T> (users, restaurants, menu).
 */
export async function apiRequest<T>(
  path: string,
  options: RequestOptions = {}
): Promise<ApiResponse<T>> {
  const { response, payload } = await performFetch(path, options);

  if (isApiResponse<T>(payload)) {
    if (!payload.success) {
      throw new ApiError(
        payload.message || defaultStatusMessage(response.status),
        {
          status: response.status,
          code: "HTTP",
          details: payload.data,
        }
      );
    }
    return payload;
  }

  throw new ApiError("Unexpected response format from the server.", {
    status: response.status,
    code: "HTTP",
    details: payload,
  });
}

/**
 * For endpoints returning root-level DTOs directly (orders, support).
 */
export async function apiRequestRoot<T>(
  path: string,
  options: RequestOptions = {}
): Promise<T> {
  const { response, payload } = await performFetch(path, options);

  if (payload === null || typeof payload !== "object") {
    throw new ApiError("Unexpected response format from the server.", {
      status: response.status,
      code: "HTTP",
      details: payload,
    });
  }

  return payload as T;
}

export function getApiBaseUrl(): string {
  return API_BASE_URL;
}
