export type UserRole = 'ADMIN' | 'TRAVEL_MANAGER' | 'TRAVELER';

export interface User {
  id: string;
  username: string;
  email: string;
  fullName: string;
  role: UserRole;
  createdAt: string;
  updatedAt: string;
}

export interface UserName {
  id: string;
  fullName: string;
  role: UserRole;
}

export interface UserPage {
  content: User[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface CreateUserRequest {
  username: string;
  email: string;
  fullName: string;
  password: string;
  role: UserRole;
}

export interface UpdateUserRequest {
  email: string;
  fullName: string;
  password?: string | null;
  role: UserRole;
}

export interface UserListParams {
  role?: UserRole;
  page?: number;
  size?: number;
}
