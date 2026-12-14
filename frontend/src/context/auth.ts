import { createContext, useContext } from 'react';
import type { User } from '../types/auth';

export interface AuthContextValue {
    user: User;
    /** Ends the session and goes to the login page. */
    logout: () => Promise<void>;
}

export const AuthContext = createContext<AuthContextValue | undefined>(undefined);

/** The logged-in user; only inside the authenticated layout. */
export function useAuth(): AuthContextValue {
    const value = useContext(AuthContext);
    if (!value) throw new Error('useAuth must be used inside the authenticated layout');
    return value;
}
