import { createContext, useContext } from 'react';
import type { User } from '../types/auth';

export interface Session {
    user: User;
    logout: () => Promise<void>;
}

export const SessionContext = createContext<Session | undefined>(undefined);

/** The logged-in user; only inside the shell. */
export function useSession(): Session {
    const value = useContext(SessionContext);
    if (!value) throw new Error('useSession must be used inside the shell');
    return value;
}
