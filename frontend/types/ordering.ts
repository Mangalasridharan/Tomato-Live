/**
 * Ordering, restaurant, tracking, and support domain types aligned with
 * the Spring Boot backend DTOs and enums.
 */

export type OrderStatus =
  | "PLACED"
  | "ACCEPTED"
  | "READY"
  | "PICKED_UP"
  | "DELIVERED"
  | "CANCELLED";

export type PaymentStatus = "PENDING" | "PAID" | "FAILED" | "REFUNDED";

export type DispatchStatus =
  | "NOT_STARTED"
  | "SEARCHING"
  | "OFFER_PENDING"
  | "ASSIGNED"
  | "CANCELLED";

export type DelayReason =
  | "NONE"
  | "PAYMENT_PENDING"
  | "AWAITING_RESTAURANT_ACCEPTANCE"
  | "KITCHEN_PREPARATION"
  | "SEARCHING_FOR_RIDER"
  | "OFFER_PENDING"
  | "RIDER_OFFLINE"
  | "ON_THE_WAY"
  | "DELIVERED"
  | "CANCELLED"
  | string;

export interface Restaurant {
  id: string;
  ownerId: string;
  name: string;
  address: string;
  latitude: number;
  longitude: number;
  active: boolean;
  createdAt?: string;
  updatedAt?: string;
}

export interface MenuItem {
  id: string;
  restaurantId: string;
  name: string;
  description: string;
  price: number;
  category: string;
  vegetarian: boolean;
  available: boolean;
  imageUrl: string;
}

export interface OrderItem {
  id: string;
  menuItemId: string;
  itemName: string;
  quantity: number;
  unitPrice: number;
}

/**
 * Matches backend root-level com.tomato_live.backend.dto.OrderResponse
 */
export interface Order {
  id: string;
  restaurantId: string;
  customerId: string;
  assignedRiderId: string | null;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  dispatchStatus: DispatchStatus;
  total: number;
  deliveryAddress: string;
  deliveryLatitude: number;
  deliveryLongitude: number;
  items: OrderItem[];
  createdAt: string;
  updatedAt: string;
}

export interface CreateOrderItemInput {
  menuItemId: string;
  quantity: number;
}

export interface CreateOrderPayload {
  restaurantId: string;
  items: CreateOrderItemInput[];
  deliveryAddress: string;
  deliveryLatitude: number;
  deliveryLongitude: number;
}

export interface CartItem {
  menuItemId: string;
  name: string;
  price: number;
  quantity: number;
  vegetarian: boolean;
  imageUrl: string;
  category: string;
}

export interface CartState {
  restaurant: Pick<Restaurant, "id" | "name" | "address"> | null;
  items: CartItem[];
}

/**
 * Matches backend com.tomato_live.backend.dto.TrackingSnapshotResponse
 */
export interface TrackingSnapshot {
  orderId: string;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  dispatchStatus: DispatchStatus;
  restaurant: {
    id: string;
    name: string;
    lat: number;
    lng: number;
  } | null;
  rider: {
    id: string;
    lat: number | null;
    lng: number | null;
    online: boolean;
    updatedAt: string | null;
  } | null;
  deliveryLocation: {
    lat: number;
    lng: number;
  } | null;
  etaSeconds: number | null;
  estimatedDeliveryAt: string | null;
  timestamp: string;
}

export interface TrackingOrderStatusPayload {
  orderId: string;
  status: OrderStatus;
  timestamp: string;
}

export interface TrackingRiderAssignedPayload {
  orderId: string;
  riderId: string;
  dispatchStatus: DispatchStatus;
  timestamp: string;
}

export interface TrackingRiderLocationPayload {
  orderId: string;
  riderId: string;
  lat: number;
  lng: number;
  updatedAt: string;
}

export interface TrackingEtaUpdatedPayload {
  orderId: string;
  etaSeconds: number | null;
  estimatedDeliveryAt: string | null;
  timestamp: string;
}

export interface TrackingRiderOfflinePayload {
  orderId: string;
  riderId: string;
  timestamp: string;
}

export interface TrackingCompletedPayload {
  orderId: string;
  status: OrderStatus;
  timestamp: string;
}

/**
 * Matches backend com.tomato_live.backend.dto.SupportRequest
 */
export interface SupportRequest {
  orderId: string;
  question: string;
}

/**
 * Matches backend com.tomato_live.backend.dto.SupportResponse
 */
export interface SupportResponse {
  orderId: string;
  question: string;
  answer: string;
  orderStatus: OrderStatus;
  paymentStatus: PaymentStatus;
  dispatchStatus: DispatchStatus;
  delayReason: DelayReason | null;
  etaSeconds: number | null;
  estimatedDeliveryAt: string | null;
  aiGenerated: boolean;
  timestamp: string;
}
