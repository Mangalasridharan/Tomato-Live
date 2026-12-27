import { apiRequest } from "@/lib/api/client";
import type { MenuItem, Restaurant } from "@/types/ordering";

/**
 * Matches backend com.tomato_live.backend.dto.RestaurantResponse
 * (wrapped in ApiResponse<T>)
 */
interface BackendRestaurantResponse {
  id: string;
  ownerId: string;
  name: string;
  address: string;
  latitude: number;
  longitude: number;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

/**
 * Matches backend com.tomato_live.backend.dto.MenuItemResponse
 * (wrapped in ApiResponse<T>)
 */
interface BackendMenuItemResponse {
  id: string;
  restaurantId: string;
  name: string;
  description: string | null;
  price: number | string;
  category: string;
  vegetarian: boolean;
  available: boolean;
  imageUrl: string | null;
  createdAt: string;
  updatedAt: string;
}

function normalizeRestaurant(data: BackendRestaurantResponse): Restaurant {
  return {
    id: data.id,
    ownerId: data.ownerId,
    name: data.name,
    address: data.address,
    latitude: data.latitude,
    longitude: data.longitude,
    active: data.active,
    createdAt: data.createdAt,
    updatedAt: data.updatedAt,
  };
}

function normalizeMenuItem(data: BackendMenuItemResponse): MenuItem {
  return {
    id: data.id,
    restaurantId: data.restaurantId,
    name: data.name,
    description: data.description ?? "",
    price: Number(data.price),
    category: data.category,
    vegetarian: data.vegetarian,
    available: data.available,
    imageUrl: data.imageUrl ?? "",
  };
}

export async function getRestaurants(): Promise<Restaurant[]> {
  const response = await apiRequest<BackendRestaurantResponse[]>(
    "/api/restaurants",
    {
      method: "GET",
      auth: true,
    }
  );
  return response.data.map(normalizeRestaurant);
}

export async function getRestaurantById(id: string): Promise<Restaurant> {
  const response = await apiRequest<BackendRestaurantResponse>(
    `/api/restaurants/${encodeURIComponent(id)}`,
    {
      method: "GET",
      auth: true,
    }
  );
  return normalizeRestaurant(response.data);
}

export async function getRestaurantMenu(
  restaurantId: string
): Promise<MenuItem[]> {
  const response = await apiRequest<BackendMenuItemResponse[]>(
    `/api/restaurants/${encodeURIComponent(restaurantId)}/menu`,
    {
      method: "GET",
      auth: true,
    }
  );
  return response.data.map(normalizeMenuItem);
}
