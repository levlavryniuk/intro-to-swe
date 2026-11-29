import { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { Link, Navigate, useLocation } from 'react-router-dom';
import { api, onUnauthorized } from './api.js';

const AuthContext = createContext(null);

/** Knows who is signed in (local sign-in until the Core Platform of Team 2 provides one). */
export function AuthProvider({ children }) {
  const [me, setMe] = useState(null);

  const refresh = useCallback(async () => {
    const res = await api.get('/api/public/me');
    const current = res.ok ? res.data : { authenticated: false };
    setMe(current);
    return current;
  }, []);

  useEffect(() => {
    refresh();
  }, [refresh]);

  // When the session has expired, an API call answers 401: check again, so RequireRole sends the user to sign in.
  useEffect(() => {
    onUnauthorized(() => refresh());
    return () => onUnauthorized(null);
  }, [refresh]);

  /** Resolves to { ok } or { ok: false, message }. On failure the user stays shown as signed in. */
  const signOut = useCallback(async () => {
    const res = await api.signOut();
    if (res.ok) {
      await refresh();
      return { ok: true };
    }
    const failed = { ok: false, message: `Sign-out did not work. ${res.data.message}` };
    // Ask the server whether the session is still there. Without a clear answer, keep showing the user as signed in.
    const check = await api.get('/api/public/me');
    if (!check.ok) return failed;
    setMe(check.data);
    return check.data.authenticated ? failed : { ok: true };
  }, [refresh]);

  return <AuthContext.Provider value={{ me, refresh, signOut }}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  return useContext(AuthContext);
}

/** Shows the page only to the given role; others are sent to sign in. The API enforces the same rule. */
export function RequireRole({ role, children }) {
  const { me } = useAuth();
  const location = useLocation();
  if (!me) {
    return <p className="empty">Loading…</p>;
  }
  if (!me.authenticated) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }
  if (me.role !== role) {
    return (
      <div className="card">
        <h1>No access</h1>
        <p>This page is for {role === 'STAFF' ? 'admissions staff' : 'applicants'} only.</p>
        <Link to={me.role === 'STAFF' ? '/staff' : '/applicant'}>Go to your page</Link>
      </div>
    );
  }
  return children;
}
