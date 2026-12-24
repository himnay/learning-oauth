// Runs server.js against a small fake Keycloak and checks what /callback accepts and refuses.
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
import { after, before, test } from 'node:test';
import { SignJWT, exportJWK, generateKeyPair } from 'jose';

const CLIENT_ID = 'node-pkce-app';
let keycloak, issuer, app, appUrl, privateKey;
let idTokenClaims; // what the fake Keycloak puts in the next ID token, on top of the valid claims
let tokenRequest; // the last form posted to the token endpoint

const freePort = () => new Promise((resolve) => {
  const server = http.createServer().listen(0, () => {
    const { port } = server.address();
    server.close(() => resolve(port));
  });
});

const inFiveMinutes = () => Math.floor(Date.now() / 1000) + 300;
const signToken = (claims) =>
  new SignJWT({ exp: inFiveMinutes(), ...claims }).setProtectedHeader({ alg: 'RS256', kid: 'test' }).sign(privateKey);

before(async () => {
  const keys = await generateKeyPair('RS256');
  privateKey = keys.privateKey;
  const publicJwk = { ...(await exportJWK(keys.publicKey)), kid: 'test', alg: 'RS256' };

  keycloak = http.createServer(async (req, res) => {
    const json = (body) => res.setHeader('Content-Type', 'application/json').end(JSON.stringify(body));
    if (req.url.endsWith('/openid-configuration')) {
      return json({
        issuer,
        authorization_endpoint: `${issuer}/auth`,
        token_endpoint: `${issuer}/token`,
        jwks_uri: `${issuer}/certs`,
        end_session_endpoint: `${issuer}/logout`,
      });
    }
    if (req.url.endsWith('/certs')) return json({ keys: [publicJwk] });

    let form = '';
    for await (const chunk of req) form += chunk;
    tokenRequest = new URLSearchParams(form);
    return json({
      access_token: await signToken({ sub: 'demo' }),
      id_token: await signToken({ iss: issuer, aud: CLIENT_ID, preferred_username: 'demo', ...idTokenClaims }),
      token_type: 'Bearer',
    });
  });
  await new Promise((resolve) => keycloak.listen(0, resolve));
  const keycloakUrl = `http://localhost:${keycloak.address().port}`;
  issuer = `${keycloakUrl}/realms/learning`;

  const port = await freePort();
  appUrl = `http://localhost:${port}`;
  app = spawn(process.execPath, [fileURLToPath(new URL('../server.js', import.meta.url))], {
    env: { ...process.env, PORT: port, APP_BASE_URL: appUrl, KEYCLOAK_URL: keycloakUrl },
    stdio: ['ignore', 'pipe', 'ignore'],
  });
  await new Promise((resolve) => app.stdout.once('data', resolve));
});

after(() => {
  app.kill();
  keycloak.close();
});

/** Starts a login and returns what the browser would now hold: the session cookie and the URL parameters. */
async function startLogin() {
  const res = await fetch(`${appUrl}/login`, { redirect: 'manual' });
  const params = new URL(res.headers.get('location')).searchParams;
  return { cookie: res.headers.get('set-cookie').split(';')[0], state: params.get('state'), nonce: params.get('nonce'), params };
}

const callback = (cookie, query) =>
  fetch(`${appUrl}/callback?${new URLSearchParams(query)}`, { headers: { cookie }, redirect: 'manual' });

test('a correct callback logs the user in under a new session ID', async () => {
  const { cookie, state, nonce, params } = await startLogin();
  idTokenClaims = { nonce };

  const res = await callback(cookie, { code: 'abc', state });

  assert.equal(res.status, 302);
  const newCookie = res.headers.get('set-cookie').split(';')[0];
  assert.notEqual(newCookie, cookie);
  const me = await fetch(`${appUrl}/api/me`, { headers: { cookie: newCookie } }).then((r) => r.json());
  assert.equal(me.user.preferred_username, 'demo');

  const verifierHash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(tokenRequest.get('code_verifier')));
  assert.equal(params.get('code_challenge'), Buffer.from(verifierHash).toString('base64url'));
  assert.equal(params.get('code_challenge_method'), 'S256');
});

test('a wrong state is refused before any token is requested', async () => {
  const { cookie } = await startLogin();
  tokenRequest = undefined;

  const res = await callback(cookie, { code: 'abc', state: 'not-the-state' });

  assert.equal(res.status, 400);
  assert.equal(tokenRequest, undefined);
});

test('an ID token with the wrong nonce, audience, issuer or expiry does not log the user in', async () => {
  const wrongClaims = [
    { nonce: 'other' },
    { aud: 'another-client' },
    { iss: 'http://evil.example' },
    { exp: 1 },
  ];
  for (const wrong of wrongClaims) {
    const { cookie, state, nonce } = await startLogin();
    idTokenClaims = { nonce, ...wrong };

    const res = await callback(cookie, { code: 'abc', state });

    assert.ok(res.status >= 400, `${JSON.stringify(wrong)} gave ${res.status}`);
    const me = await fetch(`${appUrl}/api/me`, { headers: { cookie } }).then((r) => r.json());
    assert.equal(me.authenticated, false);
  }
});

test('error text from the URL is shown as text, not run as HTML', async () => {
  const { cookie, state } = await startLogin();
  const script = '<script>alert(1)</script>';

  for (const query of [{ error: script }, { error: script, state }, { error: 'x', error_description: script, state }]) {
    const page = await callback(cookie, query).then((r) => r.text());
    assert.ok(!page.includes('<script>'), page);
  }
});

test('the state works only once, even if Keycloak reported an error', async () => {
  const { cookie, state } = await startLogin();

  const first = await callback(cookie, { error: 'access_denied', state }).then((r) => r.text());
  assert.match(first, /access_denied/);

  const second = await callback(cookie, { code: 'abc', state }).then((r) => r.text());
  assert.match(second, /No login in progress/);
});
