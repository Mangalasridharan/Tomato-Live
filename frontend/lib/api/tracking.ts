import {
  ApiError,
  buildApiUrl,
  extractErrorMessage,
  getValidAuthToken,
  triggerUnauthorized,
} from "@/lib/api/client";
import type {
  TrackingCompletedPayload,
  TrackingEtaUpdatedPayload,
  TrackingOrderStatusPayload,
  TrackingRiderAssignedPayload,
  TrackingRiderLocationPayload,
  TrackingRiderOfflinePayload,
  TrackingSnapshot,
} from "@/types/ordering";

export interface TrackingStreamCallbacks {
  onOpen?: () => void;
  onSnapshot?: (data: TrackingSnapshot) => void;
  onOrderStatus?: (data: TrackingOrderStatusPayload) => void;
  onRiderAssigned?: (data: TrackingRiderAssignedPayload) => void;
  onRiderLocation?: (data: TrackingRiderLocationPayload) => void;
  onEtaUpdated?: (data: TrackingEtaUpdatedPayload) => void;
  onRiderOffline?: (data: TrackingRiderOfflinePayload) => void;
  onHeartbeat?: (timestamp: string) => void;
  onCompleted?: (data: TrackingCompletedPayload) => void;
  onError?: (error: ApiError) => void;
}

interface ParsedSseEvent {
  event: string;
  data: string;
}

function parseSseChunk(block: string): ParsedSseEvent | null {
  const lines = block.split(/\r?\n/);
  let eventName = "message";
  const dataLines: string[] = [];

  for (const line of lines) {
    if (!line || line.startsWith(":")) continue;
    if (line.startsWith("event:")) {
      eventName = line.slice(6).trim();
    } else if (line.startsWith("data:")) {
      dataLines.push(line.slice(5).trimStart());
    }
  }

  if (dataLines.length === 0) return null;
  return {
    event: eventName,
    data: dataLines.join("\n"),
  };
}

function dispatchEvent(
  parsed: ParsedSseEvent,
  callbacks: TrackingStreamCallbacks
): void {
  try {
    const json = JSON.parse(parsed.data);
    switch (parsed.event) {
      case "snapshot":
        callbacks.onSnapshot?.(json as TrackingSnapshot);
        break;
      case "order_status":
        callbacks.onOrderStatus?.(json as TrackingOrderStatusPayload);
        break;
      case "rider_assigned":
        callbacks.onRiderAssigned?.(json as TrackingRiderAssignedPayload);
        break;
      case "rider_location":
        callbacks.onRiderLocation?.(json as TrackingRiderLocationPayload);
        break;
      case "eta_updated":
        callbacks.onEtaUpdated?.(json as TrackingEtaUpdatedPayload);
        break;
      case "rider_offline":
        callbacks.onRiderOffline?.(json as TrackingRiderOfflinePayload);
        break;
      case "heartbeat":
        callbacks.onHeartbeat?.(
          typeof json?.timestamp === "string"
            ? json.timestamp
            : new Date().toISOString()
        );
        break;
      case "tracking_completed":
        callbacks.onCompleted?.(json as TrackingCompletedPayload);
        break;
      default:
        break;
    }
  } catch {
    // Ignore malformed event payloads safely
  }
}

/**
 * Consumes GET /api/orders/{id}/track using fetch() streaming with a Bearer
 * Authorization header (never putting the JWT in the URL).
 * Returns once the server closes the stream or the signal is aborted.
 */
export async function streamOrderTracking(
  orderId: string,
  callbacks: TrackingStreamCallbacks,
  signal: AbortSignal
): Promise<"completed" | "closed" | "aborted"> {
  const token = getValidAuthToken();

  let response: Response;
  try {
    response = await fetch(
      buildApiUrl(`/api/orders/${encodeURIComponent(orderId)}/track`),
      {
        method: "GET",
        headers: {
          Accept: "text/event-stream",
          Authorization: `Bearer ${token}`,
        },
        cache: "no-store",
        signal,
      }
    );
  } catch (error) {
    if (signal.aborted || (error instanceof DOMException && error.name === "AbortError")) {
      return "aborted";
    }
    throw new ApiError(
      "Unable to connect to live tracking stream. Retrying…",
      { code: "NETWORK", details: error }
    );
  }

  if (!response.ok) {
    let payload: unknown = null;
    try {
      payload = await response.json();
    } catch {
      payload = null;
    }
    if (response.status === 401) {
      triggerUnauthorized();
      throw new ApiError("Your session has expired. Please sign in again.", {
        status: 401,
        code: "AUTH_EXPIRED",
      });
    }
    throw new ApiError(extractErrorMessage(payload, response.status), {
      status: response.status,
      code: "HTTP",
      details: payload,
    });
  }

  if (!response.body) {
    throw new ApiError("Live tracking stream returned an empty body.", {
      code: "HTTP",
    });
  }

  callbacks.onOpen?.();

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let sawCompleted = false;

  const wrappedCallbacks: TrackingStreamCallbacks = {
    ...callbacks,
    onCompleted: (data) => {
      sawCompleted = true;
      callbacks.onCompleted?.(data);
    },
  };

  try {
    while (!signal.aborted) {
      const { value, done } = await reader.read();
      if (done) break;

      buffer += decoder.decode(value, { stream: true });
      const blocks = buffer.split(/\r?\n\r?\n/);
      buffer = blocks.pop() ?? "";

      for (const block of blocks) {
        const parsed = parseSseChunk(block);
        if (parsed) {
          dispatchEvent(parsed, wrappedCallbacks);
        }
      }
    }

    if (buffer.trim()) {
      const parsed = parseSseChunk(buffer);
      if (parsed) {
        dispatchEvent(parsed, wrappedCallbacks);
      }
    }
  } catch (error) {
    if (signal.aborted || (error instanceof DOMException && error.name === "AbortError")) {
      return "aborted";
    }
    throw new ApiError("Tracking connection interrupted.", {
      code: "NETWORK",
      details: error,
    });
  } finally {
    try {
      reader.releaseLock();
    } catch {
      // Ignore release errors
    }
  }

  if (signal.aborted) return "aborted";
  return sawCompleted ? "completed" : "closed";
}
