import http from './http';

export interface LoginRequest { username: string; password: string; code?: string; }
export interface LoginResponse { token: string; username: string; displayName: string; userId: number; }

export function login(data: LoginRequest) {
  return http.post<unknown, { data: LoginResponse }>('/auth/login', data);
}

export function logout() { return http.post('/auth/logout'); }

export function changePassword(data: { currentPassword: string; newPassword: string }) {
  return http.post('/auth/change-password', data);
}
