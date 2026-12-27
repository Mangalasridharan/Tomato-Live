import { apiRequestRoot, ApiError } from "@/lib/api/client";
import type {
  CreateOrderPayload,
  Order,
  OrderStatus,
} from "@/types/ordering";

/**
 * Matches backend root-level com.tomato_live.backend.dto.OrderResponse.
 * Note: Backend exposes NO collection GET /api/orders endpoint.
 */
interface BackendOrderResponse {
  id: string;
  restaurantId: string;
  customerId: string;
  assignedRiderId: string | null;
  status: Order["status"];
  paymentStatus: Order["paymentStatus"];
  dispatchStatus: Order["dispatchStatus"];
  total: number | string;
  deliveryAddress: string;
  deliveryLatitude: number;
  deliveryLongitude: number;
  items: Array<{
    id: string;
    menuItemId: string;
    itemName: string;
    quantity: number;
    unitPrice: number | string;
  }>;
  createdAt: string;
  updatedAt: string;
}

function normalizeOrder(data: BackendOrderResponse): Order {
  return {
    id: data.id,
    restaurantId: data.restaurantId,
    customerId: data.customerId,
    assignedRiderId: data.assignedRiderId ?? null,
    status: data.status,
    paymentStatus: data.paymentStatus,
    dispatchStatus: data.dispatchStatus,
    total: Number(data.total),
    deliveryAddress: data.deliveryAddress,
    deliveryLatitude: data.deliveryLatitude,
    deliveryLongitude: data.deliveryLongitude,
    items: (data.items ?? []).map((item) => ({
      id: item.id,
      menuItemId: item.menuItemId,
      itemName: item.itemName,
      quantity: item.quantity,
      unitPrice: Number(item.unitPrice),
    })),
    createdAt: data.createdAt,
    updatedAt: data.updatedAt,
  };
}

export async function createOrder(
  payload: CreateOrderPayload,
  options: { idempotencyKey: string }
): Promise<Order> {
  if (!options.idempotencyKey) {
    throw new ApiError("Missing Idempotency-Key for order submission.", {
      code: "CONFIG",
    });
  }

  const data = await apiRequestRoot<BackendOrderResponse>("/api/orders", {
    method: "POST",
    auth: true,
    headers: {
      "Idempotency-Key": options.idempotencyKey,
    },
    body: payload,
  });
  return normalizeOrder(data);
}

export async function getOrderById(id: string): Promise<Order> {
  const data = await apiRequestRoot<BackendOrderResponse>(
    `/api/orders/${encodeURIComponent(id.trim())}`,
    {
      method: "GET",
      auth: true,
    }
  );
  return normalizeOrder(data);
}

export async function updateOrderStatus(
  orderId: string,
  status: OrderStatus
): Promise<Order> {
  const data = await apiRequestRoot<BackendOrderResponse>(
    `/api/orders/${encodeURIComponent(orderId.trim())}/status`,
    {
      method: "POST",
      auth: true,
      body: { status },
    }
  );
  return normalizeOrder(data);
}
