# WeBoss Friends release setup

## Access requests

Users open Friends, sign in with Google and select **Request access**. The
administrator reviews requests under **Acceso a Amigos** in WeBoss Admin on
Windows. Existing Friends profiles and their data are preserved. Their owners
also request access when the gate is activated.

Approving a request shows a six-digit code in WeBoss Admin for the administrator
to send manually. The code is tied to the requesting Google account and is
consumed when redeemed. It expires after 48 hours or five failed attempts.
Regeneration invalidates the previous code. The administrator can also revoke
access after redemption. The gate controls the Friends service only.

### Database rollout

1. Run the access migration and its [acceptance tests](../supabase/tests/friends_access_acceptance.sql)
   on a test database.
2. Coordinate activation with distribution of the compatible APK. Older APKs
   lack the entry field, and the new APK expects the access migration.
3. Verify that the live project has the preceding Friends migrations. Apply
   the access migration in one transaction and verify a request, approval and
   redemption on Android, including with an existing profile.

WeBoss Admin uses the existing Supabase Management API connection and requires
SQL access. Code issuance is available through the private database functions.

## Shared playlists

Friends can publish selected playlists from their profile settings. Visibility starts disabled and applies only to accepted friends. Hiding them revokes remote access immediately. A published playlist is a snapshot. Publish it again after editing to replace the snapshot. It contains playable YouTube track references and display names. Local files and personal uploads are excluded.

Opening a shared playlist shows its tracks. Downloads use the existing Android download queue. Copy creates an editable local playlist in a single database transaction and preserves the order, including repeated songs. Copies and completed downloads belong to the friend who created them.

Friends needs a dedicated Supabase project, Google OAuth clients for the APK signatures and an owned HTTPS host for invitation links. Use separate hosts and Supabase projects for test and production.

## Supabase and Google

1. Apply the [Friends migrations](../supabase/migrations) in order to the dedicated project. Keep Friends tables in the private schema and the authenticated RPC in the default exposed schema. [Supabase migration workflow](https://supabase.com/docs/guides/deployment/database-migrations)
2. In Google Cloud, create a Web OAuth client and an Android OAuth client for each distribution signature. Use `com.metrolist.music` for release and `com.metrolist.music.debug` for debug. Register every Android client's actual **SHA-1** signing fingerprint. Use `gradlew.bat :androidApp:signingReport` or the `apksigner verify --print-certs` command from the Android SDK against the APK you will distribute.
3. Enable the Google provider in Supabase Auth. Configure the Web client and the Android client IDs following the [native Android configuration](https://supabase.com/docs/guides/auth/social-sign-in/auth-google?platform=android&queryGroups=platform). Keep nonce verification enabled. During OAuth testing, allowlist both test Google accounts on the consent screen if the project is still in testing mode.
4. Provide these environment variables when building Android, or add the equivalent Gradle properties to the local user Gradle configuration.

| Build variable | Value |
| --- | --- |
| `WEBOSS_FRIENDS_SUPABASE_URL` | HTTPS Supabase project URL |
| `WEBOSS_FRIENDS_SUPABASE_KEY` | Project publishable or legacy anon key |
| `WEBOSS_FRIENDS_GOOGLE_CLIENT_ID` | Web OAuth client ID |
| `WEBOSS_FRIENDS_LINK_HOST` | Owned DNS hostname of the invitation site, without a scheme, port or path |

Only the public key and public Web client ID belong in the APK. Keep OAuth client secrets and Supabase service-role keys out of the APK and the invitation site.

## Invitation site and APK

Set `WEBOSS_FRIENDS_RELEASE_SHA256` and/or `WEBOSS_FRIENDS_DEBUG_SHA256` for the website build using the same certificates' **SHA-256** fingerprints, with colon separators. Each variable accepts multiple fingerprints separated by commas. Release and debug correspond to different package names. Use a debug-only test host for validating the website's **Open WeBoss** button with the debug APK. When both associations are published, that button targets the release package. Android resolves verified links using its own link handling preferences.

- For Vercel, set the project Root Directory to `friends-invite` and add the fingerprint variable for the environment. The included configuration builds the site and rewrites valid invitations to the landing page.
- For another static host, run `node friends-invite/build.mjs`, publish `friends-invite/dist`, and rewrite `/friends/add/<10-digit friend ID>` to `/index.html` while preserving the requested URL. Serve `/.well-known/assetlinks.json` directly as JSON over HTTPS with status 200. The landing page shows and copies the ID even when Android cannot open the app. It does not contact Supabase.
- For the signed upgrade, build `gradlew.bat :androidApp:assembleRelease` with the release keystore settings and compare the artifact fingerprint with the installed APK. Use `gradlew.bat :androidApp:assembleDebug` for a separate debug install. The Google OAuth setup and App Links must match the intended variant's package and certificate.

After installation, check the domain with:

```powershell
adb shell pm verify-app-links --re-verify com.metrolist.music
adb shell pm get-app-links com.metrolist.music
```

Use `com.metrolist.music.debug` for debug. Confirm the domain reports `verified` before checking links with the app closed, already open and signed out. See [Android App Links verification](https://developer.android.com/training/app-links/verify-applinks).

## Acceptance checks

- Run [Friends SQL acceptance](../supabase/tests/friends_acceptance.sql) through `psql -v ON_ERROR_STOP=1 -f` on a local test database initialized with the migration. The test transaction rolls back fixture data.
- Use two Android devices and two Google accounts to try ID, QR and WhatsApp invitations. Accept, reject, cancel, remove, relaunch and sign back in. Confirm the ID and existing friendships stay attached to the account. Test the manual website copy path with WeBoss absent.
- Verify current track, pause, background playback, offline expiry and reconnection. Check private Wrapped, sharing to accepted friends, and revocation after switching to private or removing a friend. Confirm a third account cannot see either activity or Wrapped.
- Send a room invitation, open it from Solicitudes and listen together. Verify host approval when enabled, expired invitations, closed rooms and different configured servers.
- Install the candidate over the signed baseline and check the library, queue button, normal playback and the Friends screens with the app's phone and wide-screen navigation.
