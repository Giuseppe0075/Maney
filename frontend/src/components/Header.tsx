import { useLocation, useNavigate } from 'react-router-dom';
import { authApi } from '../api/auth';
import { useTheme } from '../context/theme';
import './Header.css';

export function Header() {
  const { theme, toggleTheme } = useTheme();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const isLoggedInArea = pathname.startsWith('/user');

  const handleLogout = async () => {
    try {
      await authApi.logout();
    } finally {
      navigate('/login');
    }
  };

  return (
    <header className="header">
      <div className="header-content">
        <h1 className="logo">Maney</h1>
        <div>
          {isLoggedInArea && (
            <button className="theme-toggle" onClick={handleLogout} aria-label="Logout">
              Esci
            </button>
          )}
          <button
            className="theme-toggle"
            onClick={toggleTheme}
            aria-label="Toggle theme"
          >
            {theme === 'light' ? '🌙' : '☀️'}
          </button>
        </div>
      </div>
    </header>
  );
}
