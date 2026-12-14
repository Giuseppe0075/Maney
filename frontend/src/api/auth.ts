import { api } from './client';
import type { LoginRequest, RegisterRequest, User } from '../types/auth';

export const authApi = {
    login: (credentials: LoginRequest) => api.post<User>('/user/login', credentials),
    register: (data: RegisterRequest) => api.post<User>('/user/register', data),
    logout: () => api.post<void>('/user/logout'),
    /** The logged-in user, or an ApiError with status 401 if the session is missing or expired. */
    me: () => api.get<User>('/user/me'),
    /** Deletes everything the user entered or imported; the login stays. The server needs the word "DELETE". */
    deleteData: () => api.post<void>('/user/me/delete-data', { confirm: 'DELETE' }),
};
