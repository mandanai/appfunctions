# Security and data handling

This describes what the AppFunction Testing Agent does with credentials and with the data of the apps it
talks to, and what it deliberately does not do. It is written for people who deploy the agent against an
enterprise AI Gateway.

> **Using an enterprise Gateway does not by itself guarantee the confidentiality of your data.** The
> gateway operator, the upstream model provider and your organization's own policies still govern how
> prompts, AppFunctions metadata and tool results are handled once they leave the device. The controls
> below reduce what is sent and where; they do not replace those policies.

## Credentials

- Credentials are entered at runtime in a provider profile. None is hardcoded in Kotlin, resources,
  Gradle files tracked by git, scripts, tests or documentation. The one exception is the `retail`
  flavor, below.
- A credential is encrypted with AES-256-GCM under a non-exportable Android Keystore key and stored
  as ciphertext in a separate `credentials` DataStore. The ciphertext is bound to its credential
  reference, so a blob copied under another name does not decrypt. Plaintext exists only in memory
  (`Secret`, which never prints its value).
- Profiles keep only non-sensitive settings. Header names that carry credentials (`Authorization`,
  `X-API-Key`, `api_key`, `access_token`, `refresh_token`, `Cookie`, `Set-Cookie` and similar) cannot be
  stored as plain custom headers; they must be secret headers, which are encrypted like the main
  credential. The extra request body may not carry credential-named fields.
- **Recovery.** If a stored credential can never be decrypted again (the Keystore key was invalidated or
  removed, or the entry is corrupt) it is removed and the profile shows "could not be recovered, enter it
  again". A failure that may pass (a busy Keystore) never deletes anything; the request fails with
  "secure storage temporarily unavailable" and can be retried.
- Plaintext keys left by older versions are migrated into the credential store and removed.
- **Not covered:** the Keystore key has no unlocked-device or user-authentication requirement, so
  voice sessions started from the lock screen can still read credentials. Room (conversations) is not
  encrypted at rest.

### The `retail` flavor

The `retail` flavor bakes `GEMINI_API_KEY` into `BuildConfig` from a `-PGEMINI_API_KEY` build argument.
This is a known exception to "no keys in build output": anyone with the APK can extract that key. It is
kept for demos only. Do not distribute `retail` builds, and use the `standard` flavor, which takes keys
at runtime, for anything that touches enterprise credentials. CI passes a placeholder, never a real key.

## Network

- A credential is sent only to the endpoint of the profile it belongs to. Requests are built per
  profile; there is no shared client-level header, interceptor or cookie jar.
- **Credential and endpoint are bound.** A conversation remembers the address its profile had when it
  was started. If the profile's base URL is later changed, that conversation stops (it is not sent to
  the old address with the new credential) until the person picks the model again. Changing a profile's
  base URL removes its stored credential and secret headers unless they are entered again, and a
  connection test of an edited address never uses the stored credential.
- Redirects are never followed (OpenAI-compatible and Gemini clients), so a credential header cannot be
  carried to another host. Base URLs must be `https`; `http` to loopback hosts works only in debug
  builds and only for a profile that opts in.
- Release builds trust system and user-installed CAs so that gateways behind a corporate CA work.
  Certificate and hostname verification is never relaxed. Anyone who can install a CA on the device can
  therefore read this traffic; manage that through device policy.
- **Gemini Live** passes its key as a URL query parameter. Every message, log line and error that could
  contain that URL is redacted, and a failed connection is rethrown without it. Moving the key to a
  header depends on the Live endpoint accepting that and is not done.

## Logs, errors and diagnostics

- Request and response bodies are never logged. Logs carry status, sizes and counts. Release builds also
  strip `Log.v/d/i`; debug builds keep them, so the code, not the build type, is what keeps content out.
- A central redactor masks `Authorization`, `Cookie`, `Set-Cookie`, `X-API-Key`, `api_key`,
  `access_token`, `refresh_token`, bearer tokens, URL user info and credential query parameters, plus the
  profile's own credential header, its secret headers and the literal secret values (so a gateway that
  echoes your key back does not leak it). It is applied where errors are created, to provider results,
  to chat error notices before they are stored, to tool errors and to the log lines above.
- There is no crash-reporting or analytics SDK, and nothing is sent to any telemetry service. If one is
  ever added it must not receive conversation or AppFunctions data and must use the redactor.
- Connection diagnostics are shown on screen only; there is no export. Copying tool results or schemas
  marks the clipboard entry sensitive. A revealed credential can be pasted into its field but not
  copied out of it.

## Backups

The Room database (conversations, tool results, per-conversation profile snapshots) and the whole
`datastore/` directory (profiles, tool policies, encrypted credentials) are excluded from cloud backup
and device transfer, for both the Android 12+ and the legacy rules. `BackupRulesTest` pins this.
Backups made by **older** versions may still contain plaintext keys or conversations: rotate any key
that was ever stored in one.

## Providers and consent

- There is no automatic fallback from one provider to another. If a profile cannot be used, the message
  fails with a reason.
- New conversations take their default model only from the active profile. Models of other profiles are
  not requested until that profile is activated.
- **Voice (Gemini Live) is Gemini-only.** Starting it while another profile is active asks first,
  naming where audio, tool declarations and results will go. The system assistant surface cannot ask,
  so it refuses; start voice from the app.
- **Image generation always runs on Gemini.** It is offered on other providers' conversations only if
  "Allow image prompts to Google Gemini" is on (off by default).
- Moving a conversation that already has messages to a profile with a different address asks first,
  because its history is sent there from the next message on.

## What AppFunctions data reaches the model

Everything an app exposes (function descriptions, parameter schemas, app instructions) and everything a
function returns can be sent to the selected provider. You can limit this in two places:

1. **Developers**, by shipping `app/src/main/assets/appfunction_data_policy.json`:

   ```json
   {
     "default": { "results": "REDACTED", "redactFields": ["email", "phone"] },
     "packages": { "com.example.notes": { "metadata": "MINIMAL" } },
     "functions": { "com.example.chat/sendMessage": { "results": "STATUS_ONLY" } },
     "disabledInternalTools": ["generateImage"]
   }
   ```

   `metadata`: `FULL`, `MINIMAL` (ids, parameter names and types, no description text) or `NONE`
   (not offered). `results`: `FULL`, `REDACTED` (named fields removed at any depth, no images) or
   `STATUS_ONLY` (only that the call finished; error detail withheld too). Internal tool ids are
   `getCurrentLocation`, `geocodeAddress`, `generateImage`.
2. **The person**, under Settings > Data sharing, per app and for the agent's own tools.

Rules only accumulate: a function is subject to the strictest of the default, its package's and its own
rule, and the person's settings can only add to what was shipped. Results are filtered before they are
stored in the conversation, so a provider that is sent the whole history never receives the withheld
data. A missing file means no limits; a file that is present but malformed limits everything.

## Reporting

Report suspected vulnerabilities privately to the maintainers rather than in a public issue.
