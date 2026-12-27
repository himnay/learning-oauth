# <span style="color:hsl(55,80%,50%)">oauth-ui — the web app that logs in</span>

`oauth-ui` is the OAuth client of this project: an Express server and one static page. It logs the user
in at Keycloak, keeps the tokens in its session, and calls the API for the page. How the login works, and
why each step is there, is explained in the [main README](../README.md#how-the-login-works). This page
covers the code and how to run it.

<a id="table-of-contents"></a>
## <span style="color:hsl(141,80%,58%)"><a name="h-00-table-of-contents"><img src="images/icons/heading/README/00-table-of-contents.svg" height="36" align="middle" alt="Table of contents"></a></span>

1. 🧭 [A tour of server.js](#tour)
2. 🚀 [Run it](#start-everything)
3. ⚙️ [Configuration](#configuration)
4. 🔌 [Endpoints](#endpoints)
5. ✅ [Tests](#tests)

<a id="tour"></a>
## <span style="color:hsl(278,80%,58%)">1. 🧭 <a name="h-01-a-tour-of-server-js"><img src="images/icons/heading/README/01-a-tour-of-server-js.svg" height="36" align="middle" alt="A tour of server.js"></a></span>

The file follows the order of a login:

1. **`getDiscovery`** asks Keycloak for the addresses of its endpoints and public keys, once, and
   remembers them. Only the realm's address is configured.
2. **`createCodeVerifier` and `createCodeChallenge`** are PKCE in two lines: 32 random bytes, and their
   SHA-256 hash.
3. **`/login`** creates verifier, `state` and `nonce`, stores them in the session and redirects to
   Keycloak.
4. **`/callback`** compares the `state` first and then deletes the stored values, so each login attempt
   gets one callback. It exchanges the code for tokens, verifies the ID token with
   [`jose`](https://github.com/panva/jose), and moves the user to a new session. Error texts from the URL
   are escaped before they are shown, because anyone can write a link with a script in `error=`.
5. **`getAccessToken`** returns the current access token. If it expires within 10 seconds, it uses the
   refresh token to get a new one first. Keycloak's access tokens last 5 minutes here.
6. **`/api/greeting`** sends that token to the API and passes the answer to the page, including the
   `WWW-Authenticate` header, so that the page can show why a call was refused.
7. **`/logout`** deletes the session and sends the browser to Keycloak's logout. Without that second step,
   Keycloak would still remember the user, and the next login would need no password.

The page, `public/index.html`, asks `/api/me` whether someone is logged in. If so, it calls
`/api/greeting` immediately and shows the result.

<a id="start-everything"></a>
## <span style="color:hsl(331,80%,58%)">2. 🚀 <a name="h-02-run-it"><img src="images/icons/heading/README/02-run-it.svg" height="36" align="middle" alt="Run it"></a></span>

Start Keycloak and the API first, as in the [quick start](../README.md#quick-start). Then:

```bash
cd oauth-ui
npm install        # first time only
npm start          # or: npm run dev, which restarts when a file changes
```

It prints the three addresses it uses:

```text
App:      http://localhost:4000
Keycloak: http://localhost:8080/realms/learning
API:      http://localhost:8081
```

A quick check without a browser:

```bash
curl -s http://localhost:4000/api/me            # {"authenticated":false}
curl -si http://localhost:4000/login | head -5  # 302, Location: http://localhost:8080/realms/learning/…
curl -s http://localhost:4000/api/greeting      # {"error":"not logged in"}
```

Sessions are kept in memory, so a restart logs everyone out. Two problems belong to this module only:

<img src="images/tables/README/run-it.webp" width="700" alt="Table: Run it (node: bad option: --env-file-if-exists=.env, session expired, please log in again)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Run it -->
| What you see | Cause and fix |
|---|---|
| `node: bad option: --env-file-if-exists=.env` | Node is older than 22.9 |
| `session expired, please log in again` | The refresh token has expired too, or was refused. Log in again |

</details>

For everything else see [Troubleshooting](../README.md#troubleshooting) in the main README.

<a id="configuration"></a>
## <span style="color:hsl(0,80%,58%)">3. ⚙️ <a name="h-03-configuration"><img src="images/icons/heading/README/03-configuration.svg" height="36" align="middle" alt="Configuration"></a></span>

The defaults work as they are. To change something, set an environment variable, or copy `.env.example` to
`.env` and edit it. Git ignores `.env`, and both npm scripts load it.

<img src="images/tables/README/configuration.webp" width="700" alt="Table: Configuration (PORT, APP_BASE_URL, KEYCLOAK_URL, KEYCLOAK_REALM, KEYCLOAK_CLIENT_ID, SESSION_SECRET, API_URL)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Configuration -->
| Variable | Default | Notes |
|---|---|---|
| `PORT` | `4000` | The port to listen on |
| `APP_BASE_URL` | `http://localhost:4000` | The address in the browser. `/callback` is added to it |
| `KEYCLOAK_URL` | `http://localhost:8080` | |
| `KEYCLOAK_REALM` | `learning` | |
| `KEYCLOAK_CLIENT_ID` | `node-pkce-app` | |
| `SESSION_SECRET` | `dev-only-secret` | Signs the session cookie. Use a long random value outside your own machine |
| `API_URL` | `http://localhost:8081` | |

</details>

If you change the port, Keycloak has to know the new address, because it redirects only to registered
ones. Change `PORT` and `APP_BASE_URL` here, and `redirectUris`, `webOrigins`, `rootUrl` and
`post.logout.redirect.uris` in `oauth-keycloak/keycloak/realm-export.json`. Then recreate Keycloak.

<a id="endpoints"></a>
## <span style="color:hsl(200,80%,58%)">4. 🔌 <a name="h-04-endpoints"><img src="images/icons/heading/README/04-endpoints.svg" height="36" align="middle" alt="Endpoints"></a></span>

<img src="images/tables/README/endpoints.webp" width="700" alt="Table: Endpoints (GET /, GET /login, GET /callback, GET /api/me, GET /api/greeting, GET /logout)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Endpoints -->
| Request | What it does |
|---|---|
| `GET /` | The page |
| `GET /login` | Starts a login |
| `GET /callback` | Keycloak sends the browser back here |
| `GET /api/me` | Who is logged in, the contents of the tokens, and the PKCE values |
| `GET /api/greeting` | Calls the API. Returns `request`, `status`, `wwwAuthenticate` and `body` |
| `GET /logout` | Logs out here and at Keycloak |

</details>

<a id="tests"></a>
## <span style="color:hsl(30,80%,55%)">5. ✅ <a name="h-05-tests"><img src="images/icons/heading/README/05-tests.svg" height="36" align="middle" alt="Tests"></a></span>

`npm test` starts `server.js` against a small fake Keycloak, which can also send wrong tokens. The tests
cover a good login, a wrong `state`, ID tokens with a wrong nonce, audience, issuer or expiry, a second use
of the same `state`, and a script in the error text.
