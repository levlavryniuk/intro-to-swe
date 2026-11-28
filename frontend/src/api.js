// Calls the Spring Boot REST API. Every call resolves to { ok, status, data } and never throws,
// so pages can show the server's message (and its per-field errors) directly.

function csrfToken() {
  const match = document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]+)/);
  return match ? decodeURIComponent(match[1]) : '';
}

// Called when an API call answers 401, so an expired session sends the user back to sign in (see auth.jsx).
let unauthorizedHandler = null;

export function onUnauthorized(handler) {
  unauthorizedHandler = handler;
}

/** A body that is not JSON is shown only when it is a short line of plain text (not an HTML error page). */
function plainTextMessage(response, text) {
  const type = response.headers.get('Content-Type') || '';
  const trimmed = text.trim();
  if (type.startsWith('text/plain') && trimmed.length > 0 && trimmed.length <= 200 && !trimmed.includes('<')) {
    return trimmed;
  }
  return undefined;
}

async function request(method, url, body) {
  const headers = { Accept: 'application/json' };
  const options = { method, headers, credentials: 'same-origin' };
  if (method !== 'GET') {
    headers['X-XSRF-TOKEN'] = csrfToken();
  }
  if (body instanceof FormData || body instanceof URLSearchParams) {
    options.body = body;
  } else if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    options.body = JSON.stringify(body);
  }

  let response;
  try {
    response = await fetch(url, options);
  } catch {
    return { ok: false, status: 0, data: { message: 'The server cannot be reached. Check your connection and try again.' } };
  }
  const text = await response.text();
  let data = {};
  try {
    data = text ? JSON.parse(text) : {};
  } catch {
    data = { message: plainTextMessage(response, text) };
  }
  if (data === null || typeof data !== 'object') {
    data = {};
  }
  if (!response.ok && !data.message) {
    if (response.status === 403 && method !== 'GET') {
      // A missing or stale CSRF token looks like this.
      data.message = 'Your session has expired or the page is out of date. Reload the page and try again.';
    } else {
      data.message = {
        401: 'Please sign in first.',
        403: 'You do not have access to this.',
        413: 'Each file must be a PDF of at most 15 MB.',
      }[response.status] || `Something went wrong (${response.status}).`;
    }
  }
  if (response.status === 401 && url.startsWith('/api/') && unauthorizedHandler) {
    unauthorizedHandler();
  }
  return { ok: response.ok, status: response.status, data };
}

export const api = {
  get: (url) => request('GET', url),
  post: (url, body = {}) => request('POST', url, body),
  put: (url, body) => request('PUT', url, body),
  /** Spring Security's sign-in endpoint takes a form, not JSON. */
  signIn: (email, password) => request('POST', '/login', new URLSearchParams({ email, password })),
  signOut: () => request('POST', '/logout'),
};
