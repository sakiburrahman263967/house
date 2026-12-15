import { useState } from 'react';
import { Link, useNavigate, useLocation } from 'react-router-dom';
import { useTheme } from '../context/ThemeContext.jsx';
import { Sun, Moon } from 'lucide-react';

export default function Navbar() {
  const [query, setQuery] = useState('');
  const navigate = useNavigate();
  const location = useLocation();
  const { theme, toggleTheme } = useTheme();

  const submit = (event) => {
    event.preventDefault();
    if (!query.trim()) return;
    navigate(`/search?q=${encodeURIComponent(query.trim())}`);
  };

  // Check if adult category is active via search query or hash
  const isAdultActive =
    location.pathname === '/' &&
    (location.search.includes('cat=adult') ||
      (typeof window !== 'undefined' &&
        (window.location.search.includes('cat=adult') || window.location.hash.includes('cat=adult'))));

  const isHomeActive = location.pathname === '/' && !isAdultActive;
  const isIptvActive = location.pathname === '/iptv';
  const isSettingsActive = location.pathname === '/settings';

  const handleAdultClick = () => {
    if (location.pathname === '/') {
      setTimeout(() => {
        const el = document.getElementById('category-pills') || document.getElementById('catalogs-section');
        if (el) el.scrollIntoView({ behavior: 'smooth' });
      }, 50);
    }
  };

  return (
    <header className="sticky top-0 z-40 w-full border-b border-white/10 bg-[#0f1422]/70 backdrop-blur-2xl px-4 py-3 sm:px-6">
      <div className="mx-auto flex max-w-7xl items-center justify-between gap-4">
        {/* Logo & Brand Identity */}
        <Link to="/" className="group flex shrink-0 items-center gap-3">
          <div className="grid h-10 w-10 place-items-center rounded-2xl bg-gradient-to-tr from-blue-600 to-indigo-500 p-0.5 shadow-lg shadow-blue-600/30">
            <div className="grid h-full w-full place-items-center rounded-[14px] bg-[#0c101c]">
              <img
                src="https://media.giphy.com/media/3o7aCSPqXE5C6T8tBY/giphy.gif"
                alt="Mr Naughty Browser"
                className="h-6 w-6 rounded-[10px] object-cover animate-pulse group-hover:animate-none"
              />
            </div>
          </div>
          <div className="flex flex-col">
            <span className="text-lg font-black tracking-tight text-white sm:text-xl">
              <span className="bg-gradient-to-r from-blue-400 to-indigo-300 bg-clip-text text-transparent">
                Mr Naughty
              </span>
              Browser
            </span>
            <span className="text-[10px] font-semibold tracking-wide text-slate-400">
              by <strong className="font-bold text-blue-400">Sakibur Rahman</strong>
            </span>
          </div>
        </Link>

        {/* Theme Toggle (Dark / White) */}
        <button
          type="button"
          onClick={toggleTheme}
          title={`Switch to ${theme === 'dark' ? 'White' : 'Dark'} theme`}
          className="rounded-lg px-3 py-1.5 text-xs font-bold border transition-all flex items-center gap-2 shrink-0"
          style={{
            borderColor: theme === 'dark' ? 'rgba(255,255,255,0.2)' : 'rgba(0,0,0,0.2)',
            background: theme === 'dark' ? 'rgba(255,255,255,0.05)' : 'rgba(0,0,0,0.05)',
            color: theme === 'dark' ? '#ffffff' : '#000000',
          }}
        >
          {theme === 'dark' ? <Sun className="h-4 w-4 text-yellow-400" /> : <Moon className="h-4 w-4 text-indigo-600" />}
          <span>{theme === 'dark' ? '🌙 Dark' : '☀️ White'}</span>
        </button>

        {/* VisionOS Navigation Pills */}
        <nav className="hidden items-center gap-1.5 rounded-full bg-white/5 p-1 border border-white/10 backdrop-blur-md sm:flex">
          <Link
            to="/"
            className={`rounded-full px-4 py-1.5 text-xs font-semibold transition-all ${
              isHomeActive
                ? 'bg-blue-600 text-white shadow-md shadow-blue-600/40'
                : 'text-white/70 hover:text-white hover:bg-white/5'
            }`}
          >
            Home
          </Link>
          <Link
            to="/iptv"
            className={`rounded-full px-4 py-1.5 text-xs font-semibold transition-all flex items-center gap-1.5 ${
              isIptvActive
                ? 'bg-red-600 text-white shadow-md shadow-red-600/40'
                : 'text-white/70 hover:text-white hover:bg-white/5'
            }`}
          >
            <span className="h-1.5 w-1.5 rounded-full bg-red-400 animate-pulse" />
            <span>Live TV</span>
          </Link>
          <Link
            to="/?cat=adult"
            onClick={handleAdultClick}
            className={`rounded-full px-4 py-1.5 text-xs font-semibold transition-all flex items-center gap-1.5 ${
              isAdultActive
                ? 'bg-rose-600 text-white shadow-md shadow-rose-600/50'
                : 'text-white/70 hover:text-white hover:bg-white/10'
            }`}
            style={
              isAdultActive
                ? {
                    backgroundColor: '#e11d48',
                    color: '#ffffff',
                    boxShadow: '0 4px 14px rgba(225, 29, 72, 0.45)'
                  }
                : undefined
            }
          >
            <span
              className="h-1.5 w-1.5 rounded-full animate-pulse"
              style={{ backgroundColor: isAdultActive ? '#ffffff' : '#fb7185' }}
            />
            <span>Adult 18+</span>
          </Link>
          <Link
            to="/settings"
            className={`rounded-full px-4 py-1.5 text-xs font-semibold transition-all ${
              isSettingsActive
                ? 'bg-blue-600 text-white shadow-md shadow-blue-600/40'
                : 'text-white/70 hover:text-white hover:bg-white/5'
            }`}
          >
            Addons
          </Link>
        </nav>

        {/* Creator Attribution Chip */}
        <div className="hidden lg:flex items-center gap-2 rounded-full bg-blue-500/10 px-3 py-1 text-xs font-semibold text-blue-300 border border-blue-400/25">
          <span className="relative flex h-2 w-2">
            <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-blue-400 opacity-75" />
            <span className="relative inline-flex h-2 w-2 rounded-full bg-blue-500" />
          </span>
          <span>Created by <strong className="font-bold text-white">Sakibur Rahman</strong></span>
        </div>

        {/* Search Bar */}
        <form onSubmit={submit} className="flex min-w-0 max-w-sm flex-1 items-center gap-2">
          <div className="relative w-full">
            <input
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              aria-label="Search movies & series"
              placeholder="Search movies & shows..."
              className="spatial-input w-full rounded-xl pl-9 pr-3 py-2 text-xs sm:text-sm text-white placeholder-white/40"
            />
            <svg
              className="absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-white/40 pointer-events-none"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
            >
              <circle cx="11" cy="11" r="8" />
              <line x1="21" y1="21" x2="16.65" y2="16.65" />
            </svg>
          </div>
          <button
            type="submit"
            className="btn-spatial-blue shrink-0 rounded-xl px-3.5 py-2 text-xs sm:text-sm font-semibold shadow-md"
          >
            Search
          </button>
        </form>
      </div>

      {/* Mobile Subnav */}
      <div className="mt-2.5 flex items-center justify-between border-t border-white/5 pt-2 text-xs sm:hidden">
        <div className="flex gap-3 font-semibold">
          <Link to="/" className={isHomeActive ? 'text-blue-400 font-bold' : 'text-white/70'}>
            Home
          </Link>
          <Link to="/iptv" className={`flex items-center gap-1 ${isIptvActive ? 'text-red-400 font-bold' : 'text-white/70'}`}>
            <span className="h-1.5 w-1.5 rounded-full bg-red-400 animate-pulse" />
            <span>Live TV</span>
          </Link>
          <Link
            to="/?cat=adult"
            onClick={handleAdultClick}
            className={`flex items-center gap-1 ${isAdultActive ? 'text-rose-400 font-bold' : 'text-white/70'}`}
          >
            <span className="h-1.5 w-1.5 rounded-full bg-rose-500 animate-pulse" />
            <span>Adult 18+</span>
          </Link>
          <Link to="/settings" className={isSettingsActive ? 'text-blue-400 font-bold' : 'text-white/70'}>
            Addons
          </Link>
        </div>
        <span className="text-[11px] font-medium text-white/50">By Sakibur Rahman</span>
      </div>
    </header>
  );
}
