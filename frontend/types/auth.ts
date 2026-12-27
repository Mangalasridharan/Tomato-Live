/**
 * Matches backend com.tomato_live.backend.models.UserRole
 */
export type UserRole = "CUSTOMER" | "RESTAURANT" | "RIDER" | "ADMIN";

/**
 * Roles permitted for public self-registration.
 * ADMIN is intentionally excluded.
 */
export type PublicUserRole = Exclude<UserRole, "ADMIN">;

export const PUBLIC_USER_ROLES: readonly PublicUserRole[] = [
  "CUSTOMER",
  "RESTAURANT",
  "RIDER",
] as const;

/**
 * Matches backend com.tomato_live.backend.response.ApiResponse<T>
 */
export interface ApiResponse<T> {
  success: boolean;
  message: string;
  data: T;
  timestamp: string;
}

/**
 * Matches backend com.tomato_live.backend.dto.UserResponse
 */
export interface UserResponse {
  id: string;
  name: string;
  email: string;
  role: UserRole;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
}

/**
 * Matches backend com.tomato_live.backend.dto.LoginRequest
 */
export interface LoginRequest {
  email: string;
  password: string;
}

/**
 * Matches backend com.tomato_live.backend.dto.LoginResponse
 */
export interface LoginResponse {
  token: string;
  user: UserResponse;
}

/**
 * Matches backend com.tomato_live.backend.dto.RegisterRequest
 */
export interface RegisterRequest {
  name: string;
  email: string;
  password: string;
  role?: PublicUserRole;
}

/**
 * Claims embedded by backend JwtService.generateToken
 */
export interface JwtPayload {
  sub?: string;
  userId?: string;
  role?: UserRole;
  iat?: number;
  exp?: number;
}

export interface AuthSession {
  token: string;
  user: UserResponse;
}
