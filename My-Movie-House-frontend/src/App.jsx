import { Component, lazy, Suspense, useState, useEffect } from 'react';
import { Route, Routes } from 'react-router-dom';
import Navbar from './components/Navbar.jsx';
import Footer from './components/Footer.jsx';
import Home from './pages/Home.jsx';
import AndroidAppPreview from './android-preview/AndroidAppPreview.jsx';
import { ThemeProvider } from './context/ThemeContext.jsx';

const Search   = lazy(() => import('./pages/Search.jsx'));
const Detail   = lazy(() => import('./pages/Detail.jsx'));
const Settings = lazy(() => import('./pages/Settings.jsx'));
const LiveTv   = lazy(() => import('./pages/LiveTv.jsx'));

class ErrorBoundary extends Component {
  constructor(props) {
    super(props);
    this.state = { hasError: false, error: null };
  }
  static getDerivedStateFromError(error) {
    return { hasError: true, error };
  }
  componentDidCatch(error, info) {
    console.error('App ErrorBoundary caught:', error, info);
  }
  render() {
    if (this.state.hasError) {
      return (
        <div className="mx-auto max-w-xl px-4 py-20 text-center">
          <div className="spatial-card rounded-3xl p-8 border border-rose-500/40 bg-[#0f1424] text-rose-300 shadow-2xl">
            <h2 className="text-lg font-black text-white mb-2">Display Error Encountered</h2>
            <p className="text-xs text-rose-300 font-mono mb-4 bg-black/40 p-3 rounded-xl border border-rose-500/20 text-left overflow-x-auto">
              {this.state.error?.message || 'Unknown render error occurred.'}
            </p>
            <div className="flex items-center justify-center gap-3">
              <button
                type="button"
                onClick={() => {
                  this.setState({ hasError: false, error: null });
                  window.location.hash = '#/';
                }}
                className="btn-spatial-blue rounded-xl px-4 py-2 text-xs font-bold text-white shadow-lg cursor-pointer"
              >
                ← Return to Home
              </button>
              <button
                type="button"
                onClick={() => window.location.reload()}
                className="btn-glass rounded-xl px-4 py-2 text-xs font-semibold text-white/80 hover:text-white cursor-pointer"
              >
                🔄 Refresh Page
              </button>
            </div>
          </div>
        </div>
      );
    }
    return this.props.children;
  }
}

/* ─── Full-Screen Splash Loader ─── */
function SplashScreen({ visible }) {
  return (
    <div
      style={{
        position: 'fixed',
        inset: 0,
        zIndex: 9999,
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        justifyContent: 'center',
        background: 'linear-gradient(160deg, #070b14 0%, #0b1020 60%, #080d18 100%)',
        transition: 'opacity 0.5s ease, visibility 0.5s ease',
        opacity: visible ? 1 : 0,
        visibility: visible ? 'visible' : 'hidden',
        pointerEvents: visible ? 'all' : 'none',
      }}
    >
      <div style={{ marginBottom: 20, textAlign: 'center' }}>
        <div style={{
          width: 64,
          height: 64,
          margin: '0 auto 12px auto',
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
        }}>
          <img
            src="https://media.giphy.com/media/3o7aCSPqXE5C6T8tBY/giphy.gif"
            alt="Mr Naughty Browser"
            style={{ width: '100%', height: '100%', objectFit: 'contain', borderRadius: 12 }}
          />
        </div>
        <div style={{
          fontSize: 24,
          fontWeight: 900,
          letterSpacing: '-0.5px',
          color: '#fff',
          lineHeight: 1.1,
        }}>
          Mr Naughty Browser
        </div>
        <div style={{ fontSize: 11, color: 'rgba(255,255,255,0.4)', marginTop: 4 }}>
          by Sakibur Rahman
        </div>
      </div>

      <div style={{ position: 'relative', width: 52, height: 52 }}>
        <div style={{
          position: 'absolute',
          inset: 0,
          borderRadius: '50%',
          border: '2px solid rgba(59,130,246,0.15)',
        }} />
        <div style={{
          position: 'absolute',
          inset: 0,
          borderRadius: '50%',
          border: '2px solid transparent',
          borderTopColor: '#3b82f6',
          borderRightColor: 'rgba(59,130,246,0.4)',
          animation: 'mmh-spin 0.8s linear infinite',
        }} />
        <div style={{
          position: 'absolute',
          top: '50%',
          left: '50%',
          transform: 'translate(-50%,-50%)',
          width: 8,
          height: 8,
          borderRadius: '50%',
          background: '#3b82f6',
          boxShadow: '0 0 10px 2px rgba(59,130,246,0.6)',
        }} />
      </div>

      <div style={{
        marginTop: 20,
        fontSize: 11,
        color: 'rgba(255,255,255,0.35)',
        letterSpacing: '0.08em',
      }}>
        Loading…
      </div>

      <style>{`
        @keyframes mmh-spin {
          from { transform: rotate(0deg); }
          to   { transform: rotate(360deg); }
        }
      `}</style>
    </div>
  );
}

export default function App() {
  const [splashVisible, setSplashVisible] = useState(true);
  const [viewMode, setViewMode] = useState(() => {
    try {
      const params = new URLSearchParams(window.location.search);
      if (params.get('view') === 'web') return 'web';
      return localStorage.getItem('mmh_preview_mode') === 'web' ? 'web' : 'app';
    } catch {
      return 'app';
    }
  });

  useEffect(() => {
    const timer = setTimeout(() => {
      requestAnimationFrame(() => setSplashVisible(false));
    }, 650);
    return () => clearTimeout(timer);
  }, []);

  const switchViewMode = (mode) => {
    setViewMode(mode);
    try {
      localStorage.setItem('mmh_preview_mode', mode);
    } catch {}
  };

  if (viewMode === 'app') {
    return (
      <ThemeProvider>
        <>
          <SplashScreen visible={splashVisible} />
          <ErrorBoundary>
            <AndroidAppPreview onSwitchToWebsite={() => switchViewMode('web')} />
          </ErrorBoundary>
        </>
      </ThemeProvider>
    );
  }

  return (
    <ThemeProvider>
      <>
        <SplashScreen visible={splashVisible} />

        <div className="relative min-h-screen text-slate-900 dark:text-white select-none selection:bg-blue-500/30">
        <div className="spatial-room" aria-hidden="true" />

        <div className="relative z-10 flex min-h-screen flex-col items-center justify-between p-2 sm:p-4 md:p-5 lg:p-6">
          <div className="spatial-window flex w-full max-w-[1540px] flex-1 flex-col overflow-hidden">
            <div className="flex items-center justify-between border-b border-slate-200 dark:border-white/10 bg-white/90 dark:bg-[#0b1020]/90 px-4 py-2 text-xs">
              <span className="text-slate-600 dark:text-white/60">Website Mode</span>
              <button
                type="button"
                onClick={() => switchViewMode('app')}
                className="rounded-lg bg-blue-600 px-3 py-1 font-semibold text-white hover:bg-blue-500"
              >
                Switch to Android App Preview
              </button>
            </div>
            <Navbar />

            <main className="flex-1 overflow-y-auto px-4 py-5 sm:px-6 md:px-8">
              <ErrorBoundary>
                <Suspense fallback={
                  <div className="flex items-center justify-center py-20">
                    <div className="h-6 w-6 animate-spin rounded-full border-2 border-blue-500 border-t-transparent" />
                  </div>
                }>
                  <Routes>
                    <Route path="/"                 element={<Home />} />
                    <Route path="/search"           element={<Search />} />
                    <Route path="/detail/:type/:id" element={<Detail />} />
                    <Route path="/settings"         element={<Settings />} />
                    <Route path="/iptv"             element={<LiveTv />} />
                    <Route path="/livetv"           element={<LiveTv />} />
                  </Routes>
                </Suspense>
              </ErrorBoundary>
            </main>

            <Footer />
            <div className="spatial-grab-handle" />
          </div>
        </div>
      </div>
      </>
    </ThemeProvider>
  );
}
