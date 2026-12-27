/**
 * Account-scoped local order ID history stored ONLY in this browser.
 *
 * The backend does not expose a collection GET /api/orders endpoint, so we store
 * only the order UUIDs created or looked up by the currently signed-in user on
 * this device and fetch each order's authoritative state from GET /api/orders/{id}.
 *
 * Storage keys are partitioned by userId so switching accounts never exposes
 * another user's local history.
 */

export interface LocalOrderEntry {
  id: string;
  addedAt: string;
}

const MAX_LOCAL_ORDERS = 25;

function storageKeyForUser(userId: string): string {
  return `tomato_live_order_ids_v1_${userId}`;
}

function isBrowser(): boolean {
  return typeof window !== "undefined";
}

export function isValidUuid(value: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(
    value.trim()
  );
}

export function getLocalOrderHistory(userId: string | undefined): LocalOrderEntry[] {
  if (!isBrowser() || !userId) return [];
  try {
    const raw = window.localStorage.getItem(storageKeyForUser(userId));
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(
      (entry): entry is LocalOrderEntry =>
        typeof entry === "object" &&
        entry !== null &&
        typeof (entry as LocalOrderEntry).id === "string" &&
        isValidUuid((entry as LocalOrderEntry).id)
    );
  } catch {
    return [];
  }
}

export function saveOrderToLocalHistory(
  userId: string | undefined,
  orderId: string
): void {
  if (!isBrowser() || !userId || !isValidUuid(orderId)) return;
  try {
    const current = getLocalOrderHistory(userId);
    const normalized = orderId.trim();
    const deduped = current.filter(
      (entry) => entry.id.toLowerCase() !== normalized.toLowerCase()
    );
    const next: LocalOrderEntry[] = [
      { id: normalized, addedAt: new Date().toISOString() },
      ...deduped,
    ].slice(0, MAX_LOCAL_ORDERS);
    window.localStorage.setItem(storageKeyForUser(userId), JSON.stringify(next));
  } catch {
    // Ignore storage access errors
  }
}

export function removeOrderFromLocalHistory(
  userId: string | undefined,
  orderId: string
): void {
  if (!isBrowser() || !userId) return;
  try {
    const current = getLocalOrderHistory(userId);
    const next = current.filter(
      (entry) => entry.id.toLowerCase() !== orderId.trim().toLowerCase()
    );
    window.localStorage.setItem(storageKeyForUser(userId), JSON.stringify(next));
  } catch {
    // Ignore storage access errors
  }
}
