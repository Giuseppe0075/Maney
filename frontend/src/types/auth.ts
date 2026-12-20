export interface LoginRequest {
  email: string;
  password: string;
}

export interface RegisterRequest {
  username: string;
  email: string;
  password: string;
}

export interface User {
  id: number;
  username: string;
  email: string;
  createdAt?: string;
  /** A demo account: Impostazioni offers to reset it to made-up data. */
  demo?: boolean;
}
