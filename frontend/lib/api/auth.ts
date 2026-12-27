import { apiRequest } from "@/lib/api/client";
import type {
  ApiResponse,
  LoginRequest,
  LoginResponse,
  RegisterRequest,
  UserResponse,
} from "@/types/auth";

export async function loginUser(
  payload: LoginRequest
): Promise<ApiResponse<LoginResponse>> {
  return apiRequest<LoginResponse>("/api/users/login", {
    method: "POST",
    body: {
      email: payload.email.trim().toLowerCase(),
      password: payload.password,
    },
  });
}

export async function registerUser(
  payload: RegisterRequest
): Promise<ApiResponse<UserResponse>> {
  return apiRequest<UserResponse>("/api/users/register", {
    method: "POST",
    body: {
      name: payload.name.trim(),
      email: payload.email.trim().toLowerCase(),
      password: payload.password,
      ...(payload.role ? { role: payload.role } : {}),
    },
  });
}
