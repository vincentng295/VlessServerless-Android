# VlessServerless-Android

**English** | [Tiếng Việt](README.vi.md)

An Android app that deploys a VLESS relay to **your own** Cloudflare Worker and connects through [Magic V2Ray](#requirements) using its Control API.

The app only handles setup and control. It runs no VPN of its own; the tunnel runs inside Magic V2Ray.

```
Phone (Magic V2Ray) ── VLESS + WebSocket/XHTTP + TLS ──> your Cloudflare Worker ──> Internet
```

## VLESS Encryption

Each deploy creates an X25519 key pair on the phone. The Worker stores the private key as a secret and rejects plaintext VLESS. It hides VLESS content from anything that terminates TLS in front of the Worker, **not from Cloudflare itself**, which runs the code and holds the key. Redeploy to enable it. The client needs VLESS Encryption support (Xray-core).

Worker sources are in `worker/`. The Gradle build bundles them into `app/src/main/assets/worker.js` itself (needs Node 20+ on the machine running Gradle): local names are shortened and comments are stripped, but nothing is minified onto one line or otherwise rewritten, since that kind of blob is itself a pattern Cloudflare's abuse scanning for proxy Workers appears to key on. Nothing built from these sources is ever committed, so a checkout has no deployable Worker code sitting in it.

## Features

- The subscription link lists both a WebSocket and an XHTTP node. Redeploying keeps the UUID unless you choose a new one.
- Deploys the Worker from your phone using a Cloudflare API token.
- One-tap connect and disconnect, with live connection state.
- Adds the node to Magic V2Ray, or copies the `vless://` link.
- Round robin mode: pick some or all nodes (each Worker on WebSocket and XHTTP) and balance connections between them. Needs Control API level 3.
- Custom server address (domain or IP) and optional Spoof SNI.
- English and Vietnamese interface.

## Requirements

- Android 8.0 (API 26) or later.
- Magic V2Ray (`com.huskydg.magicv2ray`) with Control API level 2 or later.
- A Cloudflare account. The free plan allows 100,000 requests per day.

## Getting started

1. Install Magic V2Ray and this app.
2. Create a [Cloudflare API token](https://dash.cloudflare.com/profile/api-tokens) with at least **Account → Workers Scripts: Edit**. See the [screenshot guide](#getting-an-api-token).
3. Paste the token into the app, check it and choose an account.
4. If the account has no `workers.dev` subdomain, enter a prefix.
5. Tap **Deploy Worker and continue**, then tap the power button.

You can choose the Worker name before deploying (default: `web-app-` plus 6 random characters). An existing Worker with that name is overwritten. A new name creates a new Worker; delete the old one in the Cloudflare dashboard if you no longer need it. To redeploy after an update, tap "Redeploy Worker" in Settings.

## Getting an API token

Open the [API token page](https://dash.cloudflare.com/profile/api-tokens), then follow these steps.

**1.** Open the API token page and tap “Create token”.

<img src="app/src/main/res/drawable-nodpi/token_step_1.jpg" width="360" alt="1">

**2.** Enter a name, then choose the “Edit Cloudflare Workers” template.

<img src="app/src/main/res/drawable-nodpi/token_step_2.jpg" width="360" alt="2">

**3.** Tap the pencil on “Zone policy” and on “Account policy” to edit them.

<img src="app/src/main/res/drawable-nodpi/token_step_3.jpg" width="360" alt="3">

**4.** Zone policy: choose “All zones”.

<img src="app/src/main/res/drawable-nodpi/token_step_4.jpg" width="360" alt="4">

**5.** Account policy: choose “All accounts”.

<img src="app/src/main/res/drawable-nodpi/token_step_5.jpg" width="360" alt="5">

**6.** Leave IP filtering empty and tap “Continue to summary”.

<img src="app/src/main/res/drawable-nodpi/token_step_6.jpg" width="360" alt="6">

**7.** Check the summary and tap “Create Token”.

<img src="app/src/main/res/drawable-nodpi/token_step_7.jpg" width="360" alt="7">

**8.** Copy the token now (it is shown only once) and paste it into the app. Never share it.

<img src="app/src/main/res/drawable-nodpi/token_step_8.jpg" width="360" alt="8">

The template grants more than the app needs. For a narrower token, keep only **Account → Workers Scripts: Edit** and limit it to your own account.

## Multiple Workers

- **Add Worker / Delete Worker** on the home screen. Delete also removes the script (and its Durable Objects) from your Cloudflare dashboard. Each Worker has its own account, token, UUID, keys and settings, plus a display name.
- **Subscription Worker** (optional): a separate small Worker serving `/sub/<random token>` with every Worker on both transports. It is updated after adding, redeploying or deleting a Worker and after leaving Settings; **Sync** retries. Anyone with this link can use all your Workers.
- **Request counts** need **Account → Account Analytics: Read** on the token, which the Workers template does not include. The free plan's 100,000 requests a day are shared by the whole account and reset at 00:00 UTC. Figures are approximate.

## Settings

| Setting | Meaning |
|---|---|
| Address | Domain or IP to connect to. Defaults to your Worker domain. |
| Path | Request path. Default: `/download`. Redeploy after changing it. |
| Transport | `WebSocket` (default) or `XHTTP` (`packet-up` mode, HTTP/2, padding obfuscated in the `_cid` cookie). The Worker accepts both; redeploy once if it was deployed by an older version. |
| Fallback website | Fetched and returned for a wrong path or UUID. Default: `https://www.wikipedia.org/`. Redeploy after changing it. |
| Spoof SNI | Domain used for SNI spoofing; also the connection target when Address is a domain. With a domain Address, empty means Address. With an IP Address, you must enter a domain, and the app still connects to the IP. Not used when the value equals the Worker domain. |
| Spoof method | Passed to Magic V2Ray as `spoofMethod`. Default: `decoy222`. |

The real SNI and HTTP `Host` are always your Worker domain.

## Limitations

- The Worker relays TCP. The only UDP it relays is DNS. This is a Cloudflare Workers platform limit, not something this app can work around: Workers have no API to open an outbound UDP socket to an arbitrary address (only inbound UDP, via Spectrum, reached public beta in December 2026 — that helps a Worker *receive* UDP, not send it out on your behalf). A relay to a full VLESS/Xray-core server (which does support UDP) is the only real fix today, and isn't what this app does.
- In practice this means:
  - **Works fine:** regular browsing, most TCP-based apps and games (e.g. Minecraft: Java Edition), DNS.
  - **Does not work:** anything that requires UDP with no TCP fallback — competitive/real-time games (CS2, Valorant, Fortnite), Minecraft: Bedrock Edition, Roblox, and voice chat (Discord voice, in-game VoIP, WebRTC).
- To reach sites behind Cloudflare, the Worker goes through a **third-party PROXYIP** by default. Its operator can see connection metadata (and the content of unencrypted traffic). Set the `BACKUP_HOSTS` variable on your Worker to use your own.

## Privacy and security

- The API token, UUID and settings are stored encrypted on the device (Android Keystore).
- The app sends the token only to the Cloudflare API.
- Your UUID and `/sub/<UUID>` link give access to your relay. Do not share them.

## Building

You need JDK 17, Node 20+, and the Android SDK (compile SDK 37).

```bash
./build.sh
```

APKs are written to `dist/`. To sign them, copy `MV2R_KEYSTORE.env.example` to `MV2R_KEYSTORE.env` and fill in the four values. Without it the APK is unsigned. Never commit that file.

In GitHub Actions, put the file's content in the `MV2R_KEYSTORE_ENV` secret. Pushing a `v*` tag then publishes a release with the signed APK.

## Project layout

| Path (under `app/src/main/java/com/huskydg/serverless/`) | Contents |
|---|---|
| `net/CloudflareClient.kt` | Cloudflare API and Worker deployment |
| `net/VlessKeys.kt` | VLESS Encryption key pair |
| `net/HopUriBuilder.kt` | `vless://` link builder |
| `net/MagicV2Ray.kt` | Magic V2Ray Control API client |
| `data/SecureStore.kt` | Encrypted storage |
| `ui/` | Jetpack Compose screens |
