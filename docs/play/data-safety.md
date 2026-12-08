# Play Data safety — draft answers

The Data safety form is a **declaration you sign**, and under-declaring is a
common cause of enforcement action. The awkward question for Zhuzha is the
BYO-key one, and it is answered conservatively below. Verify against the live
form text before submitting — Play's wording changes.

## The one genuinely debatable answer

> Does your app collect or share any of the required user data types?

**Yes — shared, not collected.**

The temptation is to answer "no": there is no backend, the developer receives
nothing, and the user supplies their own key, so the traffic is arguably
between the user and Google directly. That reasoning is why this needs writing
down rather than deciding twice.

It is still "shared" under Play's definition, because the APP transfers
user-entered text to a third party (Google's Gemini API) off the device. Play's
carve-outs do not cover it:

- **Not on-device processing** — the text genuinely leaves the device.
- **Not "ephemeral processing"** — that carve-out requires the data not be used
  for anything beyond the immediate request and not be persisted; we cannot
  assert that about Google's side on the user's behalf.
- **Not "user-initiated transfer"** — that covers the user choosing to send
  data somewhere (a share sheet, an export). Generating a chapter is the app's
  own network call.

"Collected" is NO for this row: the developer has no server and receives
nothing.

## The second answer: ML Kit's diagnostics (added 2026-12-02)

Translation (shipped 2026-11-19) brought in Google ML Kit, and ML Kit sends
Google its own diagnostics: device model and OS version, app package and
version, the language pair, latency, error codes, event types (initialisation,
model download, translation) and a per-installation identifier. Google's
[ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure)
lists it; it documents no switch to turn it off. The translated TEXT does not
leave the device.

Play counts data an SDK sends off the device as the APP's, so this is
**collected**. It is also declared **shared**, conservatively: the developer
never receives it and Google uses it for its own diagnostics and usage
analytics of ML Kit, which is not processing on the developer's behalf, so the
service-provider carve-out is not a safe reading. Over-declaring costs a line
in the listing; under-declaring is what draws enforcement.

## Data types

| Type | Collected | Shared | Purpose | Optional? |
|---|---|---|---|---|
| **App activity → other user-generated content** | No | **Yes** | App functionality | Required — it is the product |
| **App info and performance → Diagnostics** | **Yes** | **Yes** | Analytics | Required — no opt-out exists |
| **App info and performance → Other app performance data** | **Yes** | **Yes** | Analytics | Required — no opt-out exists |
| **Device or other IDs** | **Yes** | **Yes** | Analytics | Required — no opt-out exists |

What falls under it: the topic and prior-knowledge text typed at course
creation, questions asked about passages, the passages themselves, notes, and
the reading record used to shape later chapters. The three ML Kit rows are
answered "not processed ephemerally": Google stores them for analytics.

In the Russian Console the sections read «Сведения о приложении и данные о его
работе» (Диагностика; Другие данные о работе приложения) and «Идентификаторы
устройства или другие идентификаторы».

Everything else is **No / No**: no name, email, address, phone, user IDs, no
location, no financial info, no health, no contacts, no calendar, no photos or
videos, no audio, no files or docs, no browsing history, no search history, no
installed apps, no crash logs, no advertising data.

## Security practices

- **Encrypted in transit:** Yes — HTTPS to the Gemini API from the app's own
  code, and HTTPS for ML Kit's diagnostics and language-pack downloads (Google
  states the former; the latter is Google's download service).
- **Can users request data deletion:** Yes — deleting a book removes its files;
  uninstalling removes everything including the stored key. There is no server
  copy to request deletion of. ML Kit's diagnostics are held by Google and the
  developer cannot delete them; https://zhuzha.app/delete says so, and that
  uninstalling discards the installation identifier.
- **Committed to Play Families Policy:** No — not a children's app.
- **Independent security review:** No.

## Notes for the listing

- The API key is NOT a declarable data type (it is a credential the user
  supplies and which never reaches the developer), but say plainly in the
  listing that the app requires one. A reviewer meeting an unexplained
  credential prompt is a rejection risk.
- Privacy policy URL is mandatory and must be publicly reachable without a
  login. **Done:** https://zhuzha.app/privacy is live and returns 200 without a
  login (checked 2026-10-16). The repo is public now, so the note that used to
  stand here — "it must be published somewhere public" — is settled.

## Checked against the code, 2026-12-02 — supersedes the check below

The 2026-10-19 check was true when made and went stale a month later, when
translation shipped. What changed:

- **The app's OWN code still contacts only `generativelanguage.googleapis.com`**
  (key in the `x-goog-api-key` header, no HTTP logging), but ML Kit now
  contacts Google too: language packs and its diagnostics.
- **An analytics transport IS in the release build now**: the merged release
  manifest carries `com.google.android.datatransport` (`CctBackendFactory`,
  `JobInfoSchedulerService`) and ML Kit's `MlKitInitProvider`. The dependency
  grep below missed it because none of those names contains "firebase" or
  "analytics" — check the MERGED MANIFEST, not just the dependency names.
- **Not verified:** whether the Onyx pen SDK, which carries OkHttp and Retrofit,
  makes network calls of its own. Our code never calls them.
- **Merged permissions are unchanged**: INTERNET, ACCESS_NETWORK_STATE,
  WAKE_LOCK.

**Re-run this check whenever a dependency is added.** A declaration is a claim
about the build, and the build moves.

## Checked against the code, 2026-10-19 (stale since translation, see above)

Before signing a declaration, the claims above were verified rather than
recalled:

- **The only endpoint the app contacts is `generativelanguage.googleapis.com`.**
  Every other URL in the source is an XML namespace or the `aistudio.google.com`
  link the key dialog offers the reader to tap.
- **No analytics, crash-reporting or ad SDK is on the dependency list** —
  nothing matching firebase, crashlytics, analytics, admob, appsflyer, sentry,
  bugsnag or facebook.
- **The MERGED release manifest declares INTERNET, ACCESS_NETWORK_STATE and
  WAKE_LOCK, and nothing else** (plus an AndroidX-generated receiver
  permission that is not user-visible). The Onyx SDK's ten extra permissions
  are removed and stay removed — read off
  `app/build/intermediates/merged_manifest/release/`, which is where the
  merged set is legible, not off our own manifest, which only shows the
  removal directives.
