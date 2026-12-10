import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import { ThemeProvider } from './context/ThemeContext';
import { Header } from './components/Header';
import { LoginPage } from './pages/LoginPage';
import { RegisterPage } from './pages/RegisterPage';
import { PortfolioPage } from './pages/PortfolioPage';
import { HomePage } from './pages/HomePage';
import { IlliquidAssetPage } from './pages/IlliquidAssetPage';
import { AccountsPage } from './pages/AccountsPage';
import { ImportPage } from './pages/ImportPage';
import { InvestmentsPage } from './pages/InvestmentsPage';
import { InstrumentsPage } from './pages/InstrumentsPage';
import './App.css';

function App() {
    return (
        <ThemeProvider>
            <BrowserRouter>
                <Header />
                <Routes>
                    <Route path="/homepage" element={<HomePage />} />
                    <Route path="/login" element={<LoginPage />} />
                    <Route path="/user/portfolio" element={<PortfolioPage />} />
                    <Route path="/user/illiquid-asset/:id" element={<IlliquidAssetPage />} />
                    <Route path="/user/accounts" element={<AccountsPage />} />
                    <Route path="/user/import" element={<ImportPage />} />
                    <Route path="/user/investments" element={<InvestmentsPage />} />
                    <Route path="/user/instruments" element={<InstrumentsPage />} />
                    <Route path="/register" element={<RegisterPage />} />
                    {/* Landing del sito */}
                    <Route path="/" element={<Navigate to="/homepage" replace />} />
                    {/* eventuale fallback 404 in futuro */}
                </Routes>
            </BrowserRouter>
        </ThemeProvider>
    );
}

export default App;
