import { useEffect, useState } from 'react';
import { Link, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { RequireRole, useAuth } from './auth.jsx';
import { Message } from './components.jsx';
import ApplicantPage from './pages/ApplicantPage.jsx';
import HomePage from './pages/HomePage.jsx';
import SignInPage from './pages/SignInPage.jsx';
import SignUpPage from './pages/SignUpPage.jsx';
import StaffPage from './pages/StaffPage.jsx';

// Keep these paths in sync with SpaController.ROUTES on the server.
export default function App() {
  const [signOutError, setSignOutError] = useState(null);
  const location = useLocation();
  // A sign-out error belongs to the page it happened on.
  useEffect(() => setSignOutError(null), [location.pathname]);
  return (
    <>
      <TopBar onSignOutError={setSignOutError} />
      <main>
        <Message text={signOutError} kind="err" />
        <Routes>
          <Route path="/" element={<HomePage />} />
          <Route path="/signup" element={<SignUpPage />} />
          <Route path="/login" element={<SignInPage />} />
          <Route path="/applicant" element={<RequireRole role="APPLICANT"><ApplicantPage /></RequireRole>} />
          <Route path="/staff" element={<RequireRole role="STAFF"><StaffPage /></RequireRole>} />
          <Route path="*" element={<div className="card"><h1>Page not found</h1><Link to="/">Back to the start page</Link></div>} />
        </Routes>
      </main>
    </>
  );
}

function TopBar({ onSignOutError }) {
  const { me, signOut } = useAuth();
  const navigate = useNavigate();
  const [signingOut, setSigningOut] = useState(false);

  async function handleSignOut() {
    if (signingOut) return;
    setSigningOut(true);
    onSignOutError(null);
    const result = await signOut();
    setSigningOut(false);
    if (!result.ok) {
      // The session may still be alive, so do not show the user as signed out.
      onSignOutError(result.message);
      return;
    }
    navigate('/');
  }

  return (
    <header className="topbar">
      <Link className="brand" to={me?.role === 'STAFF' ? '/staff' : '/'}>
        AUK Admissions{me?.role === 'STAFF' ? ' · Staff' : ''}
      </Link>
      <nav aria-label="Main">
        {me?.authenticated ? (
          <>
            {me.role === 'APPLICANT' && <Link to="/applicant">My application</Link>}
            <span className="who">Signed in as {me.name}</span>
            <button className="link" type="button" onClick={handleSignOut} disabled={signingOut}>Sign out</button>
          </>
        ) : (
          <>
            <Link to="/applicant">My application</Link>
            <Link to="/signup">Create applicant account</Link>
            <Link to="/login">Sign in</Link>
          </>
        )}
      </nav>
    </header>
  );
}
