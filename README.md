# <span style="color:hsl(55,80%,50%)">learning-oauth — OAuth 2.0 + PKCE with Keycloak, Spring Boot and Node</span>

This project shows one complete login: a user signs in at Keycloak, a small web app receives the tokens,
and a Spring Boot API accepts a request because of them. The login is written by hand, without an OAuth
library, so that every step can be read in [`oauth-ui/server.js`](oauth-ui/server.js).

<a id="table-of-contents"></a>
## <span style="color:hsl(141,80%,58%)"><a name="h-00-table-of-contents"><img src="images/icons/heading/README/00-table-of-contents.svg" height="36" align="middle" alt="Table of contents"></a></span>

1. 🎯 [Who takes part](#overview)
2. 🔐 [How the login works](#how-the-login-works)
    - 2.1 [What each random value protects](#how-pkce-works)
    - 2.2 [What the app checks before it trusts the login](#what-the-app-checks)
3. 🛡️ [How the API decides](#how-the-api-decides)
    - 3.1 [Four checks on the token](#four-checks)
    - 3.2 [From Keycloak roles to Spring authorities](#roles)
4. 🍪 [Why the browser never sees a token](#why-the-browser-doesnt-call-the-api-directly)
5. 🚀 [Quick start](#quick-start)
6. 🧪 [Experiments to try](#experiments-to-try)
7. 🗝️ [The Keycloak setup](#keycloak-setup)
    - 7.1 [What the realm import creates](#realm-import)
    - 7.2 [Which image](#keycloak-image-rhbk)
8. 📚 [Reference](#reference)
9. 🩺 [Troubleshooting](#troubleshooting)
10. 🏭 [Going to production](#going-to-production)
11. 📖 [Further reading](#references)

<a id="overview"></a>
## <span style="color:hsl(278,80%,58%)">1. 🎯 <a name="h-01-who-takes-part"><img src="images/icons/heading/README/01-who-takes-part.svg" height="36" align="middle" alt="Who takes part"></a></span>

The user should be able to use the API without giving the web app a password. So a third party that both
sides trust, Keycloak, checks the password and hands out a signed **access token**. The app shows this
token to the API.

<img src="images/diagrams/readme-01-who-takes-part.jpg" width="1000" alt="Who takes part">

<img src="images/tables/README/who-takes-part.webp" width="700" alt="Table: Who takes part (Keycloak, oauth-ui, oauth-keycloak)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Who takes part -->
| Part | Role in OAuth | Built with |
|---|---|---|
| Keycloak | **Authorization server**: logs users in and issues tokens | Docker image, configured by a file |
| [`oauth-ui`](oauth-ui/README.md) | **Client**: wants to call the API for the user | Node.js, Express |
| `oauth-keycloak` | **Resource server**: the API, accepts only valid tokens | Spring Boot 4.1, Spring Security 7 (as of 2026) |

</details>

---

<a id="how-the-login-works"></a>
## <span style="color:hsl(30,80%,58%)">2. 🔐 <a name="h-02-how-the-login-works"><img src="images/icons/heading/README/02-how-the-login-works.svg" height="36" align="middle" alt="How the login works"></a></span>

The flow is called **Authorization Code with PKCE**. The browser is sent to Keycloak and comes back with
a short-lived **code**. The app then exchanges this code for tokens in a direct call that the browser
doesn't see. The detour is there because everything in a browser redirect ends up in the history and in
logs. A code found there should be worthless.

<img src="images/diagrams/readme-02-how-the-login-works.jpg" width="1000" alt="How the login works">

<a id="how-pkce-works"></a>
### <span style="color:hsl(20,80%,58%)">2.1 What each random value protects</span>

`/login` creates three random values. Each one stops a different attack:

<img src="images/tables/README/login-creates-three-random-values-each-one-stops-a.webp" width="700" alt="Table: /login creates three random values. Each one stops a different attack (code_verifier, state, nonce)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: /login creates three random values. Each one stops a different attack -->
| Value | Where it travels | The attack it stops |
|---|---|---|
| `code_verifier` | stays in the session until the direct call to Keycloak | Somebody steals the code and exchanges it. Without the verifier Keycloak refuses |
| `state` | to Keycloak and back through the browser | Somebody sends you a link that ends *their* login in *your* browser. The value won't match your session |
| `nonce` | to Keycloak, and back inside the ID token | Somebody reuses an ID token from another login |

</details>

**PKCE** is the first row. The browser carries only the `code_challenge`, which is
`BASE64URL(SHA256(code_verifier))`. Nobody can compute the verifier back from it. When the app sends the
verifier, Keycloak hashes it and compares. The other method, `plain`, sends the verifier itself through
the browser and so protects much less. This realm refuses it.

PKCE was invented for apps that can't keep a client secret. RFC 9700 now recommends it for all clients.

<a id="what-the-app-checks"></a>
### <span style="color:hsl(80,80%,50%)">2.2 What the app checks before it trusts the login</span>

The **ID token** says who logged in. The `jose` library checks four things: the signature, with
Keycloak's public key, the issuer (`iss`), the audience (`aud` must be `node-pkce-app`) and the expiry.
`server.js` then compares the `nonce`.

Only after that does the app store the tokens, in a session with a **new ID**. If an attacker had planted
a session cookie in the browser before the login, that cookie is worth nothing afterwards.

---

<a id="how-the-api-decides"></a>
## <span style="color:hsl(200,80%,58%)">3. 🛡️ <a name="h-03-how-the-api-decides"><img src="images/icons/heading/README/03-how-the-api-decides.svg" height="36" align="middle" alt="How the API decides"></a></span>

After the login the page asks for a greeting. `oauth-ui` adds the access token and passes the request on.

<img src="images/diagrams/readme-03-how-the-api-decides.jpg" width="1000" alt="How the API decides">

The API keeps no session and never asks Keycloak about a single token. It downloads Keycloak's public
keys when the first token arrives, caches them, and checks every token by itself. That's why it can start
while Keycloak is still down.

<a id="four-checks"></a>
### <span style="color:hsl(20,80%,58%)">3.1 Four checks on the token</span>

Two lines in `application.yml` switch on all four:

```yaml
spring.security.oauth2.resourceserver.jwt:
  issuer-uri: http://localhost:8080/realms/learning
  audiences: oauth-keycloak
```

<img src="images/tables/README/four-checks-on-the-token.webp" width="700" alt="Table: Four checks on the token (Signature, Expiry (exp), Issuer (iss), Audience (aud))">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Four checks on the token -->
| Check | It refuses a token that |
|---|---|
| Signature | wasn't signed by Keycloak, or was changed afterwards |
| Expiry (`exp`) | is too old. 60 seconds of clock difference are allowed |
| Issuer (`iss`) | comes from another realm or server |
| Audience (`aud`) | is genuine, but was issued for another API |

</details>

Spring doesn't check the audience unless you set `audiences`. Without it, any token of this realm would
open this API, also one that was meant for a different service.

A failed check gives `401`, with the reason in the `WWW-Authenticate` header. If the token is fine but the
user lacks the role, the answer is `403`.

<a id="roles"></a>
### <span style="color:hsl(80,80%,50%)">3.2 From Keycloak roles to Spring authorities</span>

`SecurityConfig` holds the rules:

```java
.requestMatchers("/actuator/health", "/actuator/info").permitAll()
.requestMatchers("/api/greeting").hasRole("api-user")
.anyRequest().authenticated()
```

`hasRole("api-user")` looks for an authority called `ROLE_api-user`. Spring creates authorities only from
the `scope` claim (`SCOPE_email` and so on), while Keycloak puts roles somewhere else:

```json
"realm_access": { "roles": ["api-user", "offline_access", "default-roles-learning"] }
```

`KeycloakRealmRoleConverter` reads that claim and adds a `ROLE_…` authority for each entry. The user's
name comes from `preferred_username`, because `sub` is only a UUID.

The controller runs after all this and returns what it learned from the token (shortened):

```json
{
  "message": "Hello demo, your token was validated by oauth-keycloak (Spring Security)",
  "username": "demo",
  "email": "demo@example.com",
  "authorities": ["FACTOR_BEARER", "ROLE_api-user", "…", "SCOPE_email", "SCOPE_openid", "SCOPE_profile"],
  "audience": ["oauth-keycloak", "account"],
  "tokenExpiresAt": "2026-12-23T10:43:46Z"
}
```

`FACTOR_BEARER` comes from Spring Security 7. It records how the caller proved who they are.

---

<a id="why-the-browser-doesnt-call-the-api-directly"></a>
## <span style="color:hsl(0,80%,58%)">4. 🍪 <a name="h-04-why-the-browser-never-sees-a-token"><img src="images/icons/heading/README/04-why-the-browser-never-sees-a-token.svg" height="36" align="middle" alt="Why the browser never sees a token"></a></span>

JavaScript could call the API directly, but then it would have to hold the access token, and so could any
malicious script that gets into the page. Here the tokens stay in the server's session. The browser has
only a session cookie marked `HttpOnly`, which scripts can't read. This pattern is called
**backend for frontend** (BFF).

A malicious script could still send requests while the page is open. It couldn't take the token away and
use it elsewhere. There is also a practical advantage: the API needs no CORS rules, because the browser
never calls it.

The cookie is `SameSite=Lax`, so other sites can't send it along with a hidden request, only with a
normal link to the app.

---

<a id="quick-start"></a>
## <span style="color:hsl(56,80%,50%)">5. 🚀 <a name="h-05-quick-start"><img src="images/icons/heading/README/05-quick-start.svg" height="36" align="middle" alt="Quick start"></a></span>

You need Docker with Compose, JDK **27** and Node.js **22.9** or newer. Maven isn't needed, because the
repo has the wrapper `./mvnw`. The parent POM `com.org.llm:super-pom` must be in your local `~/.m2`. Ports
8080, 8081 and 4000 must be free.

Use three terminals, in this order:

```bash
# 1: Keycloak. Wait until the log says "Listening on: http://0.0.0.0:8080", then press Ctrl+C
cd oauth-keycloak/keycloak
docker login registry.redhat.io        # first time only; without a Red Hat account see section 7.2
docker compose up -d
docker compose logs -f keycloak

# 2: the API, from the repo root
./mvnw -pl oauth-keycloak spring-boot:run

# 3: the web app
cd oauth-ui
npm install
npm start
```

Open **http://localhost:4000** and click **Login with Keycloak**. There are two users:

<img src="images/tables/README/open-http-localhost-4000-and-click-login-with-keyc.webp" width="700" alt="Table: The two users to log in with (demo, noaccess)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: The two users to log in with -->
| User | Password | Role `api-user` | What the API answers |
|---|---|---|---|
| `demo` | `demo` | yes | **200** and the greeting |
| `noaccess` | `noaccess` | no | **403**, although the login worked |

</details>

The page shows the API's answer, the PKCE values of this login, and the contents of both tokens.

To stop, press `Ctrl+C` in terminals 2 and 3 and run `docker compose down` in `oauth-keycloak/keycloak`.

**Tests.** Both parts are tested without a running Keycloak:

```bash
./mvnw test                     # the API; TokenValidationTest signs its own good and bad tokens
cd oauth-ui && npm test         # the login; a small fake Keycloak plays the other side
```

<a id="logs-in-splunk"></a>
### <span style="color:hsl(100,80%,45%)">Logs in Splunk</span>

The application writes its log to the console as text, and as JSON to `logs/oauth-keycloak.log`. Splunk can collect this file and make it searchable. The code doesn't know about Splunk.

Splunk starts only when you accept its [General Terms](https://www.splunk.com/en_us/legal/splunk-general-terms.html). If you do, copy `.env.example` to `.env` and remove the `#` before the two settings. Then:

```bash
docker compose up -d splunk        # the first start takes a minute or two
docker compose rm -sfv splunk      # stop it and delete what it has collected
```

Open http://localhost:8000 (`admin` / `observability`), choose "Search & Reporting" and search for `index=services`. `index=services level=ERROR` shows only the errors.

Splunk reads the folder `logs` of this repo. Start the application in the main folder of the repo, or set `LOG_DIR`. All `learning-*` projects use port 8000 for Splunk, so run it for one project at a time. [learning-observability](https://github.com/himnay/learning-observability#9-logs-in-splunk) explains how it works, and how it is done in production.

---

<a id="experiments-to-try"></a>
## <span style="color:hsl(120,80%,58%)">6. 🧪 <a name="h-06-experiments-to-try"><img src="images/icons/heading/README/06-experiments-to-try.svg" height="36" align="middle" alt="Experiments to try"></a></span>

**The API**

1. **Who are you, and are you allowed?** Log in as `demo` (200), log out, log in as `noaccess` (403).
2. **Call the API without the app.** Read the `WWW-Authenticate` header in the answers:
   ```bash
   curl -i http://localhost:8081/api/greeting                                          # 401, no token
   curl -i -H 'Authorization: Bearer abc.def.ghi' http://localhost:8081/api/greeting   # 401, invalid_token
   ```
3. **Use a real token.** Add `console.log(accessToken)` to `/api/greeting` in `server.js` for a moment,
   copy the token from the log into `TOKEN`, and call the API:
   ```bash
   curl -s -H "Authorization: Bearer $TOKEN" http://localhost:8081/api/greeting
   ```
   It works from any machine that has the token. That's why a token must not leak. Change one character in
   the middle: `401`. Wait a little over 6 minutes (5 minutes lifetime, 1 minute tolerance): `401` with
   `Jwt expired`.
4. **Look inside.** A token is signed, not encrypted, so anyone can read it:
   ```bash
   node -p "JSON.parse(Buffer.from('$TOKEN'.split('.')[1], 'base64url'))"
   ```
5. **Give `noaccess` the role.** Admin console → Users → `noaccess` → Role mapping → assign `api-user`.
   Log out and in again, because roles are written into the token when it is issued: 200.
6. **Remove the audience.** Admin console → Clients → `node-pkce-app` → Client scopes →
   `node-pkce-app-dedicated`, and delete the mapper `oauth-keycloak-audience`. Log in again: 401, because
   the token is no longer meant for this API.

**The login**

7. **Leave out PKCE.** Open this address, which has no `code_challenge`:
   ```text
   http://localhost:8080/realms/learning/protocol/openid-connect/auth?response_type=code&client_id=node-pkce-app&redirect_uri=http%3A%2F%2Flocalhost%3A4000%2Fcallback&scope=openid
   ```
   Keycloak sends you straight back. The address bar shows
   `error=invalid_request&error_description=Missing+parameter%3A+code_challenge_method`, and the app says
   "No login in progress", because it didn't start this one.
8. **Send a wrong verifier.** In `/callback`, replace `pending.codeVerifier` with `'x'.repeat(43)` and log
   in: `PKCE verification failed: Code mismatch`.
9. **Watch a refresh.** Stay on the page for more than 5 minutes and click **Call oauth-keycloak again**.
   The Node log shows `[refresh] access token refreshed`, and the answer has a new `tokenExpiresAt`.

---

<a id="keycloak-setup"></a>
## <span style="color:hsl(193,80%,58%)">7. 🗝️ <a name="h-07-the-keycloak-setup"><img src="images/icons/heading/README/07-the-keycloak-setup.svg" height="36" align="middle" alt="The Keycloak setup"></a></span>

`docker compose up` starts Keycloak in development mode (`start-dev`: plain HTTP and a built-in database)
and imports [`realm-export.json`](oauth-keycloak/keycloak/realm-export.json). The data lives in the
container, so `docker compose down && docker compose up -d` always brings you back to the state of that
file. An existing realm is never imported over.

<img src="images/tables/README/the-keycloak-setup.webp" width="700" alt="Table: The Keycloak setup (Admin console (admin / admin), All endpoints of the realm (discovery), Public keys (JWKS))">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: The Keycloak setup -->
| Page | Address |
|---|---|
| Admin console (`admin` / `admin`) | http://localhost:8080/admin |
| All endpoints of the realm (discovery) | http://localhost:8080/realms/learning/.well-known/openid-configuration |
| Public keys (JWKS) | http://localhost:8080/realms/learning/protocol/openid-connect/certs |

</details>

<a id="realm-import"></a>
### <span style="color:hsl(20,80%,58%)">7.1 What the realm import creates</span>

<img src="images/tables/README/what-the-realm-import-creates.webp" width="860" alt="Table: What the realm import creates (Realm, Client, Allowed flows, pkce.code.challenge.method, Redirect URI, Address after logout, Mapper oauth-keycloak-audience, Role, Users)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: What the realm import creates -->
| Item | Value | Why |
|---|---|---|
| Realm | `learning` | A separate area with its own users, clients and keys |
| Client | `node-pkce-app`, public | A public client has no secret. PKCE protects its login |
| Allowed flows | authorization code only | The implicit flow and the password grant are switched off |
| `pkce.code.challenge.method` | `S256` | Keycloak refuses a login without PKCE |
| Redirect URI | exactly `http://localhost:4000/callback` | Codes are sent nowhere else |
| Address after logout | `http://localhost:4000/` | |
| Mapper `oauth-keycloak-audience` | adds `oauth-keycloak` to `aud` | The API accepts only tokens meant for it |
| Role | `api-user` | `/api/greeting` requires it |
| Users | `demo` with the role, `noaccess` without | To see 200 and 403 |

</details>

<a id="keycloak-image-rhbk"></a>
### <span style="color:hsl(80,80%,50%)">7.2 Which image</span>

The compose file uses the **Red Hat build of Keycloak** (RHBK), version 26.6 (as of 2026). It needs a
Red Hat account and `docker login registry.redhat.io`. If your account uses a second factor, create a
[registry service account](https://access.redhat.com/terms-based-registry/) for the login.

Without an account, use the public image of the Keycloak project. Nothing else changes:

```bash
KEYCLOAK_IMAGE=quay.io/keycloak/keycloak:26.8.0 docker compose up -d
```

Both are the same Keycloak. Red Hat's build runs on RHEL, comes with support, and is a few minor versions
behind.

Older tutorials use the image `jboss/keycloak`, which ended with version 16. There, addresses start with
`/auth/`, the admin user is set with `KEYCLOAK_USER`, and the import with `KEYCLOAK_IMPORT`. Here there is
no `/auth/`, and the names are `KC_BOOTSTRAP_ADMIN_USERNAME` and `--import-realm`.

---

<a id="reference"></a>
## <span style="color:hsl(170,80%,58%)">8. 📚 <a name="h-08-reference"><img src="images/icons/heading/README/08-reference.svg" height="36" align="middle" alt="Reference"></a></span>

**Endpoints of the API.** Those of the web app are in
[`oauth-ui/README.md`](oauth-ui/README.md#endpoints).

<img src="images/tables/README/reference.webp" width="700" alt="Table: Reference (GET /api/greeting, GET /actuator/health, GET /actuator/info)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Reference -->
| Request | Needs | Answers |
|---|---|---|
| `GET /api/greeting` | access token with audience `oauth-keycloak` and role `api-user` | `200`, `401`, `403` |
| `GET /actuator/health` | nothing | `200` with `"status":"UP"` |
| `GET /actuator/info` | nothing | name, version, issuer, Git commit, Java and OS |

</details>

**Settings of the API**, as environment variables:

<img src="images/tables/README/settings-of-the-api-as-environment-variables.webp" width="700" alt="Table: Settings of the API, as environment variables (PORT, KEYCLOAK_ISSUER_URI)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Settings of the API, as environment variables -->
| Variable | Default | Notes |
|---|---|---|
| `PORT` | `8081` | If you change it, set `API_URL` for oauth-ui too |
| `KEYCLOAK_ISSUER_URI` | `http://localhost:8080/realms/learning` | Must equal the `iss` claim character by character |

</details>

**Where things are:**

```text
oauth-keycloak/                      the API
├── keycloak/                        docker-compose.yml and realm-export.json
└── src/main/java/com/example/oauthapi/
    ├── config/SecurityConfig.java                 rules and token handling
    ├── controller/GreetingController.java         the one endpoint
    ├── model/GreetingResponse.java                its answer
    └── utils/KeycloakRealmRoleConverter.java      Keycloak roles to Spring authorities
oauth-ui/                            the web app
├── server.js                        login, refresh, call to the API, logout
├── public/index.html                the page
└── test/callback.test.js            what /callback accepts and refuses
```

---

<a id="troubleshooting"></a>
## <span style="color:hsl(20,80%,58%)">9. 🩺 <a name="h-09-troubleshooting"><img src="images/icons/heading/README/09-troubleshooting.svg" height="36" align="middle" alt="Troubleshooting"></a></span>

<img src="images/tables/README/troubleshooting.webp" width="688" alt="Table: Troubleshooting (Starting, Please login to the Red Hat Registry, Red Hat website: You are already authenticated as different user, Changes in realm-export.json have no effect, ./mvnw: Permission denied, Java …)">

<details><summary>Table as text (to search, copy and use the links)</summary>

<!-- title: Troubleshooting -->
| What you see | Cause and fix |
|---|---|
| **Starting** | |
| `Please login to the Red Hat Registry` | Run `docker login registry.redhat.io`, or use the [public image](#keycloak-image-rhbk) |
| Red Hat website: `You are already authenticated as different user` | An old login is still in the browser. Sign out, or use a private window |
| Changes in `realm-export.json` have no effect | An existing realm isn't imported again: `docker compose down && docker compose up -d` |
| `./mvnw: Permission denied` | `chmod +x mvnw` |
| Java version error | JDK 27 is required |
| `Could not get HEAD Ref` | The build reads the Git commit, and there is none. Commit once, or add `-Dmaven.gitcommitid.skip=true` |
| Port already in use | Change `PORT`, see [Reference](#reference) and [oauth-ui](oauth-ui/README.md#configuration) |
| **Logging in** | |
| `OIDC discovery failed … (is Keycloak running?)` | Keycloak isn't up yet: `docker compose logs keycloak` |
| Keycloak: `Invalid parameter: redirect_uri` | The app's address doesn't match the redirect URI in the realm |
| `No login in progress` | The Node app was restarted during the login (sessions are in memory), or the same callback was opened twice. Start again |
| `State mismatch` | A second login was started in another tab. Start again |
| **Calling the API** | |
| `oauth-keycloak not reachable` (502) | The API isn't running |
| 401, `The iss claim is not valid` | `KEYCLOAK_ISSUER_URI` and the token differ, often `127.0.0.1` against `localhost`, or `keycloak:8080` inside Docker |
| 401, `The aud claim is not valid` | The audience mapper is missing. Recreate Keycloak |
| 401, `Unable to resolve the Configuration with the provided Issuer` | The API can't reach Keycloak to fetch the keys |
| 403 for `demo` | The role is missing. Check Users → `demo` → Role mapping, then log in again |

</details>

---

<a id="going-to-production"></a>
## <span style="color:hsl(340,80%,58%)">10. 🏭 <a name="h-10-going-to-production"><img src="images/icons/heading/README/10-going-to-production.svg" height="36" align="middle" alt="Going to production"></a></span>

- **Everywhere:** HTTPS, and your own passwords instead of `admin` and `demo`.
- **Keycloak:** `start` instead of `start-dev`, a real database, a fixed `KC_HOSTNAME`.
- **oauth-ui:**
  - Set `cookie.secure: true` and a long random `SESSION_SECRET`.
  - Keep sessions in a shared store such as Redis. In memory they are lost at every restart.
  - Remove the PKCE values and token contents from `/api/me`. They are there only for learning.
  - Give the client a secret in addition to PKCE. This app runs on a server, so it can keep one.
  - If the client stays public, switch on refresh token rotation in Keycloak. RFC 9700 requires that for
    public clients, or tokens bound to the client.
  - Use a tested library such as [`openid-client`](https://github.com/panva/openid-client) instead of a
    hand-written flow.
- **oauth-keycloak:** keep the issuer and audience checks. With several APIs, use Keycloak's client roles
  (`resource_access`), so that a role counts for one API only.

---

<a id="references"></a>
## <span style="color:hsl(45,80%,50%)">11. 📖 <a name="h-11-further-reading"><img src="images/icons/heading/README/11-further-reading.svg" height="36" align="middle" alt="Further reading"></a></span>

- [RFC 6749](https://datatracker.ietf.org/doc/html/rfc6749): OAuth 2.0
- [RFC 6750](https://datatracker.ietf.org/doc/html/rfc6750): bearer tokens and the `WWW-Authenticate` header
- [RFC 7636](https://datatracker.ietf.org/doc/html/rfc7636): PKCE
- [RFC 9068](https://datatracker.ietf.org/doc/html/rfc9068): JWTs as access tokens
- [RFC 9700](https://datatracker.ietf.org/doc/html/rfc9700): OAuth 2.0 security best current practice
- [OAuth 2.0 for Browser-Based Apps](https://datatracker.ietf.org/doc/html/draft-ietf-oauth-browser-based-apps): describes the BFF pattern
- [OpenID Connect Core 1.0](https://openid.net/specs/openid-connect-core-1_0.html): ID token and `nonce`
- [Spring Security: resource server with JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
- [Keycloak documentation](https://www.keycloak.org/documentation)
