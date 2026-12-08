/*
 * Anonymous Firebase sign-in, same as the iPhone and Android apps (FirebaseAuth.swift /
 * FirebaseAuthRepository.kt), through the Firebase Auth REST API so no Firebase SDK is needed.
 * The ID token is sent as "Authorization: Bearer <token>" to the store server and the AI server.
 *
 * The refresh token is kept in localStorage, so the phone keeps the same anonymous user between
 * visits. ID tokens last one hour and are refreshed a minute before they expire.
 */
(function () {
  "use strict";
  // Firebase project of the Android app (app/google-services.json). The API key only identifies
  // the project; it is not a secret.
  const PROJECT_ID = "foodcompass-d32d2";
  const API_KEY = "AIzaSyBMBuXxwnr_C-A14OBgMUx92NBOwUV6o2o";
  const REFRESH_KEY = "fc_firebase_refresh_" + PROJECT_ID;

  let idToken = null, expiresAt = 0, pending = null;

  async function send(url, init) {
    const ctrl = new AbortController(); const t = setTimeout(() => ctrl.abort(), 15000);
    try {
      const res = await fetch(url, Object.assign({ method: "POST", signal: ctrl.signal }, init));
      const body = await res.json().catch(() => ({}));
      if (!res.ok) {
        const err = new Error("Sign-in failed: " + ((body.error && body.error.message) || "HTTP " + res.status));
        err.rejected = res.status >= 400 && res.status <= 403; // Firebase refused, not a network problem
        throw err;
      }
      return body;
    } finally { clearTimeout(t); }
  }

  function keep(token, refresh, expiresIn) {
    idToken = token;
    expiresAt = Date.now() + (Number(expiresIn) || 3600) * 1000;
    try { localStorage.setItem(REFRESH_KEY, refresh); } catch (e) { /* private mode: sign in again next visit */ }
    return token;
  }

  async function signUpAnonymously() {
    const r = await send("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + API_KEY, {
      headers: { "Content-Type": "application/json" }, body: JSON.stringify({ returnSecureToken: true }) });
    return keep(r.idToken, r.refreshToken, r.expiresIn);
  }

  async function refresh(token) {
    const r = await send("https://securetoken.googleapis.com/v1/token?key=" + API_KEY, {
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: token }).toString() });
    return keep(r.id_token, r.refresh_token, r.expires_in);
  }

  async function signIn() {
    let saved = null;
    try { saved = localStorage.getItem(REFRESH_KEY); } catch (e) { /* private mode */ }
    if (saved) {
      try { return await refresh(saved); } catch (e) {
        if (!e.rejected) throw e;
        // The anonymous user was removed or the token revoked: start a new anonymous user.
        try { localStorage.removeItem(REFRESH_KEY); } catch (e2) { /* ignore */ }
      }
    }
    return signUpAnonymously();
  }

  /** A valid ID token; signs in anonymously the first time. forceRefresh: the server refused the last one. */
  async function token(forceRefresh) {
    if (forceRefresh && !pending) idToken = null;
    if (idToken && Date.now() < expiresAt - 60000) return idToken;
    if (!pending) pending = signIn().finally(() => { pending = null; });
    return pending;
  }

  window.FCAuth = { token };
})();
