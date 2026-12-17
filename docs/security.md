# Security

## People: sign-in and roles

Sign-in works as in PGaas and EDS:

- **Passwords:** bcrypt hashes. The browser encrypts the password (RSA-OAEP with a single-use nonce from
  `/api/auth/challenge`), so it is never sent in plain text.
- **Lockout:** 5 wrong passwords lock the login for 15 minutes.
- **Sessions:** in the database, holding only the SHA-256 of the cookie's token. The cookie is HttpOnly and
  SameSite=Strict.
- **CSRF:** double-submit cookie.

| Role | May |
|---|---|
| `user` | Read the catalogue. Raise requests, see and cancel their own, issue keys for their own approved ones, preview them and send test events. See the report for their own requests. |
| `admin` | Also: see every request, approve, reject and revoke (a reason is required to reject or revoke), add events and versions, deprecate versions, manage logins. |

A user asking for someone else's registration gets `404`, so ERS does not even reveal that it exists. Only the
requester can issue a registration's key, not even an admin: the person who answers for the application holds
its key.

## Sign in with Heimdall

With `ERS_HEIMDALL_CLIENT_SECRET` set, the sign-in page also offers **Sign in with Heimdall** (OpenID Connect,
authorization code with PKCE, via Spring Security `oauth2Login`; Spring checks the ID token's RS256 signature, issuer,
audience, nonce and expiry). Passwords keep working.

- The role comes from the Heimdall account id (`sub`): `ERS_HEIMDALL_ADMINS` → admin, `ERS_HEIMDALL_USERS` → user.
  Any other account is refused, and the sign-in page shows its id for an admin to add. Taking an id off the lists
  removes its login at its next attempt; until then its sessions run out as usual.
- The first sign-in creates a login named after the account's email, marked as a Heimdall login (`heimdall_sub`), with
  no password (`password_hash` is `!`, which no bcrypt check matches). Its role is set again from the lists at every
  sign-in, so the Users page shows it with a *Heimdall* tag and no role or password controls. If a password login
  already has that name, the Heimdall sign-in is refused.
- After the sign-in the user gets an ordinary `ERS_SESSION` (SameSite=Lax for this one, since it is set at the end of a
  navigation that started at Heimdall). Spring's HTTP session (`ERS_OIDC`) only holds the sign-in while the browser
  is at Heimdall and is dropped afterwards.
- Sign out ends only the ERS session; Heimdall asks "Continue as …?" next time.

Setup: register a confidential app `ers` at Heimdall (My apps) with the redirect URIs
`http://localhost:8198/login/oauth2/code/heimdall` (kind), `http://localhost:8098/...` and `http://localhost:5176/...`
(local), then `make heimdall-secret`.

## Applications: access keys

- **Format:** `ers_` + 32 random bytes (base64url).
- **Shown once:** in the response to the issue call, sent with `Cache-Control: no-store`.
- **Stored:** only the SHA-256 and the first 12 characters, so the UI can tell keys apart.
- **Works only while approved:** revoking stops it at once, and issuing a new key replaces the old one.
- **Tied to one direction:** a consumer key cannot publish, and a producer key cannot read.

## What applications get

- **Consumers** see only the fields they registered for. Everything else in the event is dropped before the
  response is built.
- **Producers** can only publish events that fit their registration (fields, required, types).
- **Sensitive fields** (card or personal data) are marked in the catalogue, in each request and in the report.
  The admin sees a warning before approving a request that asks for them.

## Not yet

- **Rate limiting:** there is none per key.
- **Expiry:** keys do not expire on their own. Replace or revoke them.
- **Raw topics:** ERS cuts what its own API hands out, but anyone with direct access to the Kafka topic still
  reads whole events. Kafka ACLs (only ERS may read and write registered topics) would close that.
