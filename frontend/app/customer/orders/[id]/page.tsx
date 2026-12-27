"use client";

import {
  Suspense,
  useCallback,
  useEffect,
  useRef,
  useState,
  type FormEvent,
} from "react";
import Link from "next/link";
import { useParams } from "next/navigation";
import {
  AlertCircle,
  ArrowLeft,
  Bike,
  Clock,
  Loader2,
  MapPin,
  MessageSquare,
  Radio,
  RefreshCw,
  Send,
  Sparkles,
} from "lucide-react";
import { CustomerNavbar } from "@/components/customer/customer-navbar";
import { OrderSummary } from "@/components/customer/order-summary";
import { useAuth } from "@/components/providers/auth-provider";
import { ErrorState } from "@/components/shared/error-state";
import { LoadingSkeleton } from "@/components/shared/loading-skeleton";
import { OrderStatusBadge } from "@/components/shared/order-status-badge";
import { OrderTimeline } from "@/components/shared/order-timeline";
import { PaymentStatusBadge } from "@/components/shared/payment-status-badge";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { ApiError } from "@/lib/api/client";
import { getOrderById } from "@/lib/api/orders";
import { getRestaurantById } from "@/lib/api/restaurants";
import { askOrderSupport } from "@/lib/api/support";
import { streamOrderTracking } from "@/lib/api/tracking";
import { formatDateTime, formatOrderCode } from "@/lib/format";
import { saveOrderToLocalHistory } from "@/lib/orders/local-history";
import { cn } from "@/lib/utils";
import type {
  DispatchStatus,
  Order,
  Restaurant,
  SupportResponse,
  TrackingSnapshot,
} from "@/types/ordering";

const DISPATCH_LABELS: Record<DispatchStatus, string> = {
  NOT_STARTED: "Waiting for restaurant acceptance & readiness",
  SEARCHING: "Searching for a nearby rider",
  OFFER_PENDING: "Dispatch offer pending rider response",
  ASSIGNED: "Rider assigned",
  CANCELLED: "Dispatch cancelled",
};

type StreamState =
  | "idle"
  | "connecting"
  | "live"
  | "reconnecting"
  | "completed"
  | "error";

function formatEta(etaSeconds: number | null | undefined): string {
  if (etaSeconds === null || etaSeconds === undefined) return "Not available";
  if (etaSeconds <= 0) return "Arriving now";
  const mins = Math.ceil(etaSeconds / 60);
  if (mins < 60) return `${mins} min`;
  const hrs = Math.floor(mins / 60);
  const rem = mins % 60;
  return `${hrs}h ${rem}m`;
}

function CustomerOrderDetailsContent() {
  const params = useParams<{ id: string }>();
  const orderId = params?.id ?? "";
  const { user } = useAuth();

  const [order, setOrder] = useState<Order | null>(null);
  const [restaurant, setRestaurant] = useState<Restaurant | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // Live SSE tracking state
  const [tracking, setTracking] = useState<TrackingSnapshot | null>(null);
  const [streamState, setStreamState] = useState<StreamState>("idle");
  const [streamError, setStreamError] = useState<string | null>(null);
  const [lastHeartbeat, setLastHeartbeat] = useState<string | null>(null);
  const [reconnectToken, setReconnectToken] = useState(0);
  const terminalRef = useRef(false);

  // Order-specific AI support state
  const [question, setQuestion] = useState("");
  const [askingSupport, setAskingSupport] = useState(false);
  const [supportError, setSupportError] = useState<string | null>(null);
  const [supportHistory, setSupportHistory] = useState<SupportResponse[]>([]);

  const loadOrder = useCallback(async () => {
    if (!orderId) return;
    setLoading(true);
    setError(null);
    try {
      const data = await getOrderById(orderId);
      setOrder(data);
      saveOrderToLocalHistory(user?.id, data.id);
      if (data.status === "DELIVERED" || data.status === "CANCELLED") {
        terminalRef.current = true;
      } else {
        terminalRef.current = false;
      }
      try {
        const rest = await getRestaurantById(data.restaurantId);
        setRestaurant(rest);
      } catch {
        setRestaurant(null);
      }
    } catch (err) {
      setError(
        err instanceof ApiError
          ? err.message
          : "Unable to load order details."
      );
    } finally {
      setLoading(false);
    }
  }, [orderId, user]);

  useEffect(() => {
    const id = setTimeout(() => {
      void loadOrder();
    }, 0);
    return () => clearTimeout(id);
  }, [loadOrder]);

  // Authenticated SSE subscription (CUSTOMER owner only)
  const trackedOrderId = order?.id ?? null;
  const trackedCustomerId = order?.customerId ?? null;
  useEffect(() => {
    if (!trackedOrderId || user?.role !== "CUSTOMER") return;
    if (trackedCustomerId !== user.id) return;

    const controller = new AbortController();
    let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
    let cancelled = false;
    let attempts = 0;

    async function connect() {
      if (cancelled || controller.signal.aborted || !trackedOrderId) return;
      setStreamState(attempts === 0 ? "connecting" : "reconnecting");
      setStreamError(null);

      try {
        const outcome = await streamOrderTracking(
          trackedOrderId,
          {
            onOpen: () => {
              attempts = 0;
              setStreamState("live");
            },
            onSnapshot: (snapshot) => {
              setTracking(snapshot);
              setOrder((prev) =>
                prev
                  ? {
                      ...prev,
                      status: snapshot.status,
                      paymentStatus: snapshot.paymentStatus,
                      dispatchStatus: snapshot.dispatchStatus,
                      assignedRiderId:
                        snapshot.rider?.id ?? prev.assignedRiderId,
                      updatedAt: snapshot.timestamp,
                    }
                  : prev
              );
              if (
                snapshot.status === "DELIVERED" ||
                snapshot.status === "CANCELLED"
              ) {
                terminalRef.current = true;
                setStreamState("completed");
              }
            },
            onOrderStatus: (payload) => {
              setOrder((prev) =>
                prev
                  ? {
                      ...prev,
                      status: payload.status,
                      updatedAt: payload.timestamp,
                    }
                  : prev
              );
              setTracking((prev) =>
                prev
                  ? { ...prev, status: payload.status, timestamp: payload.timestamp }
                  : prev
              );
            },
            onRiderAssigned: (payload) => {
              setOrder((prev) =>
                prev
                  ? {
                      ...prev,
                      assignedRiderId: payload.riderId,
                      dispatchStatus: payload.dispatchStatus,
                      updatedAt: payload.timestamp,
                    }
                  : prev
              );
              setTracking((prev) =>
                prev
                  ? {
                      ...prev,
                      dispatchStatus: payload.dispatchStatus,
                      rider: {
                        id: payload.riderId,
                        lat: prev.rider?.lat ?? null,
                        lng: prev.rider?.lng ?? null,
                        online: prev.rider?.online ?? true,
                        updatedAt: payload.timestamp,
                      },
                      timestamp: payload.timestamp,
                    }
                  : prev
              );
            },
            onRiderLocation: (payload) => {
              setTracking((prev) =>
                prev
                  ? {
                      ...prev,
                      rider: {
                        id: payload.riderId,
                        lat: payload.lat,
                        lng: payload.lng,
                        online: true,
                        updatedAt: payload.updatedAt,
                      },
                      timestamp: payload.updatedAt,
                    }
                  : prev
              );
            },
            onEtaUpdated: (payload) => {
              setTracking((prev) =>
                prev
                  ? {
                      ...prev,
                      etaSeconds: payload.etaSeconds,
                      estimatedDeliveryAt: payload.estimatedDeliveryAt,
                      timestamp: payload.timestamp,
                    }
                  : prev
              );
            },
            onRiderOffline: (payload) => {
              setTracking((prev) =>
                prev && prev.rider
                  ? {
                      ...prev,
                      rider: {
                        ...prev.rider,
                        online: false,
                        updatedAt: payload.timestamp,
                      },
                      timestamp: payload.timestamp,
                    }
                  : prev
              );
            },
            onHeartbeat: (timestamp) => {
              setLastHeartbeat(timestamp);
            },
            onCompleted: (payload) => {
              terminalRef.current = true;
              setOrder((prev) =>
                prev
                  ? {
                      ...prev,
                      status: payload.status,
                      updatedAt: payload.timestamp,
                    }
                  : prev
              );
              setStreamState("completed");
            },
          },
          controller.signal
        );

        if (cancelled || outcome === "aborted") return;
        if (outcome === "completed" || terminalRef.current) {
          setStreamState("completed");
          return;
        }

        // Reconnect with capped backoff when closed non-terminally
        attempts += 1;
        const delayMs = Math.min(2000 * attempts, 15000);
        setStreamState("reconnecting");
        reconnectTimer = setTimeout(connect, delayMs);
      } catch (err) {
        if (cancelled || controller.signal.aborted) return;
        if (err instanceof ApiError) {
          if (err.code === "AUTH_EXPIRED" || err.status === 403 || err.status === 404) {
            setStreamState("error");
            setStreamError(err.message);
            return;
          }
          setStreamError(err.message);
        } else {
          setStreamError("Live tracking connection interrupted.");
        }

        attempts += 1;
        if (attempts <= 5) {
          const delayMs = Math.min(2000 * attempts, 15000);
          setStreamState("reconnecting");
          reconnectTimer = setTimeout(connect, delayMs);
        } else {
          setStreamState("error");
        }
      }
    }

    connect();

    return () => {
      cancelled = true;
      controller.abort();
      if (reconnectTimer) clearTimeout(reconnectTimer);
    };
  }, [trackedOrderId, trackedCustomerId, user?.id, user?.role, reconnectToken]);

  async function handleAskSupport(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!order || askingSupport) return;

    const trimmed = question.trim();
    if (!trimmed) {
      setSupportError("Enter a question about your order.");
      return;
    }
    if (trimmed.length > 500) {
      setSupportError("Question must be 500 characters or fewer.");
      return;
    }

    setSupportError(null);
    setAskingSupport(true);
    try {
      const response = await askOrderSupport({
        orderId: order.id,
        question: trimmed,
      });
      setSupportHistory((prev) => [response, ...prev]);
      setQuestion("");
    } catch (err) {
      setSupportError(
        err instanceof ApiError
          ? err.message
          : "Unable to reach order support right now."
      );
    } finally {
      setAskingSupport(false);
    }
  }

  const canTrackAndAsk =
    Boolean(order) &&
    user?.role === "CUSTOMER" &&
    order?.customerId === user?.id;

  const effectiveDispatchStatus =
    tracking?.dispatchStatus ?? order?.dispatchStatus ?? "NOT_STARTED";
  const effectiveRiderId = tracking?.rider?.id ?? order?.assignedRiderId ?? null;

  return (
    <>
      <CustomerNavbar />

      <main className="mx-auto w-full max-w-5xl flex-1 px-4 py-8 sm:px-6 space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Link
            href="/customer/orders"
            className="inline-flex items-center gap-1.5 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            Back to My Orders
          </Link>

          {order && (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={loadOrder}
              disabled={loading}
            >
              <RefreshCw
                className={cn("h-3.5 w-3.5", loading && "animate-spin")}
              />
              Refresh
            </Button>
          )}
        </div>

        {loading ? (
          <div className="space-y-4">
            <LoadingSkeleton className="h-20 w-full rounded-xl" />
            <div className="grid gap-6 lg:grid-cols-[1fr_360px]">
              <LoadingSkeleton className="h-72 w-full rounded-xl" />
              <LoadingSkeleton className="h-72 w-full rounded-xl" />
            </div>
          </div>
        ) : error || !order ? (
          <ErrorState
            title="Could not load order"
            message={error ?? "Order not found."}
            onRetry={loadOrder}
          />
        ) : (
          <>
            {/* Header */}
            <section className="flex flex-wrap items-start justify-between gap-4 rounded-xl border border-border bg-surface p-5">
              <div className="space-y-1">
                <div className="flex flex-wrap items-center gap-2.5">
                  <h1 className="text-xl font-semibold tracking-tight text-foreground">
                    Order {formatOrderCode(order.id)}
                  </h1>
                  <OrderStatusBadge status={order.status} />
                  <PaymentStatusBadge status={order.paymentStatus} />
                </div>
                <p className="text-xs text-muted-foreground">
                  Placed on {formatDateTime(order.createdAt)}
                </p>
                <p className="font-mono text-[11px] text-muted-foreground break-all">
                  ID: {order.id}
                </p>
              </div>
            </section>

            {order.paymentStatus === "PENDING" && (
              <Alert>
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600 dark:text-amber-400" />
                <AlertDescription>
                  Payment is currently{" "}
                  <span className="font-semibold text-foreground">PENDING</span>.
                  The restaurant cannot accept this order until a signed payment
                  confirmation webhook is processed (available via Swagger{" "}
                  <span className="font-mono">/docs</span> for local demos).
                </AlertDescription>
              </Alert>
            )}

            <div className="grid gap-6 lg:grid-cols-[1fr_360px] items-start">
              <div className="space-y-5">
                {/* Live SSE Tracking & ETA */}
                <section className="rounded-xl border border-border bg-surface p-5 space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Radio
                        className={cn(
                          "h-4 w-4",
                          streamState === "live"
                            ? "text-success"
                            : "text-muted-foreground"
                        )}
                      />
                      <h2 className="text-sm font-semibold text-foreground">
                        Live tracking & ETA
                      </h2>
                    </div>

                    <div className="flex items-center gap-2">
                      <Badge
                        variant={
                          streamState === "live"
                            ? "success"
                            : streamState === "error"
                              ? "default"
                              : "secondary"
                        }
                      >
                        {streamState === "live"
                          ? "Live stream"
                          : streamState === "connecting"
                            ? "Connecting…"
                            : streamState === "reconnecting"
                              ? "Reconnecting…"
                              : streamState === "completed"
                                ? "Stream completed"
                                : streamState === "error"
                                  ? "Disconnected"
                                  : "Not connected"}
                      </Badge>
                      {streamState === "error" && canTrackAndAsk && (
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          onClick={() => setReconnectToken((n) => n + 1)}
                        >
                          Reconnect
                        </Button>
                      )}
                    </div>
                  </div>

                  {streamError && (
                    <p className="text-xs text-destructive-text">{streamError}</p>
                  )}

                  {!canTrackAndAsk ? (
                    <p className="text-xs text-muted-foreground">
                      Live SSE tracking is available only to the owning{" "}
                      <span className="font-semibold text-foreground">
                        CUSTOMER
                      </span>{" "}
                      account.
                    </p>
                  ) : (
                    <div className="grid gap-3 sm:grid-cols-2">
                      <div className="rounded-lg border border-border bg-background p-3.5 space-y-1">
                        <p className="flex items-center gap-1.5 text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                          <Clock className="h-3.5 w-3.5" />
                          Estimated arrival
                        </p>
                        <p className="text-sm font-semibold text-foreground">
                          {formatEta(tracking?.etaSeconds)}
                        </p>
                        {tracking?.estimatedDeliveryAt && (
                          <p className="text-[11px] text-muted-foreground">
                            Est. {formatDateTime(tracking.estimatedDeliveryAt)}
                          </p>
                        )}
                      </div>

                      <div className="rounded-lg border border-border bg-background p-3.5 space-y-1">
                        <p className="flex items-center gap-1.5 text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                          <Bike className="h-3.5 w-3.5" />
                          Rider assignment
                        </p>
                        <p className="text-sm font-medium text-foreground">
                          {DISPATCH_LABELS[effectiveDispatchStatus]}
                        </p>
                        {effectiveRiderId && (
                          <p className="font-mono text-[11px] text-muted-foreground break-all">
                            Rider ID: {effectiveRiderId}
                            {tracking?.rider && (
                              <span className="ml-1.5 font-sans">
                                ({tracking.rider.online ? "online" : "offline"})
                              </span>
                            )}
                          </p>
                        )}
                      </div>

                      {tracking?.rider &&
                        tracking.rider.lat !== null &&
                        tracking.rider.lng !== null && (
                          <div className="sm:col-span-2 rounded-lg border border-border bg-background p-3.5 space-y-1">
                            <p className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                              Last reported rider coordinates
                            </p>
                            <p className="font-mono text-xs text-foreground">
                              {tracking.rider.lat.toFixed(6)},{" "}
                              {tracking.rider.lng.toFixed(6)}
                            </p>
                            {tracking.rider.updatedAt && (
                              <p className="text-[11px] text-muted-foreground">
                                Updated {formatDateTime(tracking.rider.updatedAt)}
                              </p>
                            )}
                          </div>
                        )}
                    </div>
                  )}

                  {lastHeartbeat && streamState === "live" && (
                    <p className="text-[11px] text-muted-foreground">
                      Last heartbeat: {formatDateTime(lastHeartbeat)}
                    </p>
                  )}
                </section>

                {/* Lifecycle timeline */}
                <section className="rounded-xl border border-border bg-surface p-5 space-y-4">
                  <h2 className="text-sm font-semibold text-foreground">
                    Order lifecycle
                  </h2>
                  <OrderTimeline order={order} />
                </section>

                {/* Delivery address */}
                <section className="rounded-xl border border-border bg-surface p-5 space-y-2">
                  <div className="flex items-center gap-2">
                    <MapPin className="h-4 w-4 text-primary" />
                    <h2 className="text-sm font-semibold text-foreground">
                      Delivery address
                    </h2>
                  </div>
                  <p className="text-sm text-foreground">
                    {order.deliveryAddress}
                  </p>
                  <p className="font-mono text-[11px] text-muted-foreground">
                    {order.deliveryLatitude.toFixed(4)},{" "}
                    {order.deliveryLongitude.toFixed(4)}
                  </p>
                </section>

                {/* Order-specific AI Support */}
                <section className="rounded-xl border border-border bg-surface p-5 space-y-4">
                  <div className="flex items-center gap-2">
                    <MessageSquare className="h-4 w-4 text-primary" />
                    <h2 className="text-sm font-semibold text-foreground">
                      Order support
                    </h2>
                  </div>

                  {!canTrackAndAsk ? (
                    <p className="text-xs text-muted-foreground">
                      Order-specific support is available only to the owning{" "}
                      <span className="font-semibold text-foreground">
                        CUSTOMER
                      </span>{" "}
                      account.
                    </p>
                  ) : (
                    <>
                      <form
                        onSubmit={handleAskSupport}
                        className="flex flex-col gap-2.5 sm:flex-row"
                      >
                        <Input
                          value={question}
                          onChange={(event) => {
                            setQuestion(event.target.value);
                            if (supportError) setSupportError(null);
                          }}
                          maxLength={500}
                          placeholder="Ask about status, payment, ETA, or delays…"
                          aria-label="Ask a question about this order"
                          disabled={askingSupport}
                        />
                        <Button
                          type="submit"
                          disabled={askingSupport}
                          className="shrink-0"
                        >
                          {askingSupport ? (
                            <>
                              <Loader2 className="h-4 w-4 animate-spin" />
                              Asking…
                            </>
                          ) : (
                            <>
                              <Send className="h-4 w-4" />
                              Ask
                            </>
                          )}
                        </Button>
                      </form>

                      {supportError && (
                        <Alert variant="destructive">
                          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
                          <AlertDescription>{supportError}</AlertDescription>
                        </Alert>
                      )}

                      {supportHistory.length > 0 && (
                        <div className="space-y-3 pt-1">
                          {supportHistory.map((item, idx) => (
                            <div
                              key={`${item.timestamp}-${idx}`}
                              className="rounded-lg border border-border bg-background p-3.5 space-y-2"
                            >
                              <div className="flex flex-wrap items-center justify-between gap-2">
                                <p className="text-xs font-medium text-muted-foreground">
                                  Q: {item.question}
                                </p>
                                <Badge
                                  variant={
                                    item.aiGenerated ? "default" : "secondary"
                                  }
                                >
                                  {item.aiGenerated ? (
                                    <>
                                      <Sparkles className="h-3 w-3" />
                                      AI generated
                                    </>
                                  ) : (
                                    "Deterministic fallback"
                                  )}
                                </Badge>
                              </div>
                              <p className="text-sm text-foreground leading-relaxed">
                                {item.answer}
                              </p>
                              <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[11px] text-muted-foreground">
                                {item.delayReason && (
                                  <span>Reason: {item.delayReason}</span>
                                )}
                                <span>{formatDateTime(item.timestamp)}</span>
                              </div>
                            </div>
                          ))}
                        </div>
                      )}
                    </>
                  )}
                </section>
              </div>

              {/* Order summary */}
              <div className="lg:sticky lg:top-24">
                <OrderSummary
                  restaurantName={
                    restaurant?.name ??
                    tracking?.restaurant?.name ??
                    `Restaurant ${order.restaurantId.slice(0, 8)}`
                  }
                  restaurantAddress={restaurant?.address}
                  lines={order.items.map((item) => ({
                    id: item.id,
                    name: item.itemName,
                    quantity: item.quantity,
                    unitPrice: item.unitPrice,
                  }))}
                  total={order.total}
                  totalLabel="Server total"
                  note="Authoritative total and historical unit prices recorded by the backend."
                />
              </div>
            </div>
          </>
        )}
      </main>
    </>
  );
}

export default function CustomerOrderDetailsPage() {
  return (
    <Suspense
      fallback={
        <>
          <div className="h-16 border-b border-border bg-surface" />
          <main className="mx-auto w-full max-w-5xl flex-1 px-4 py-8 sm:px-6 space-y-4">
            <LoadingSkeleton className="h-20 w-full rounded-xl" />
            <LoadingSkeleton className="h-72 w-full rounded-xl" />
          </main>
        </>
      }
    >
      <CustomerOrderDetailsContent />
    </Suspense>
  );
}
