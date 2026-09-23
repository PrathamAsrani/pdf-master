# Publishing IntelliPDF to Google Play

Everything below is done once, then repeated per release in about ten minutes.
There is no server, no backend and no third-party SDK to configure — the whole
release is one signed file plus a listing.

---

## 0. What you need first

| Thing | Cost | Notes |
|---|---|---|
| Google Play Console account | $25, one time | play.google.com/console — a personal account needs ID verification; a company account needs a D-U-N-S number |
| An upload keystore | free | created below; **losing it means you can never update the app again** |
| Store art | done | `store/out/` — icon, feature graphic, five screenshots |
| Privacy policy URL | free | required by Play even though the app collects nothing; a plain page on any host works. Text to use is in section 6 |

Personal accounts opened after Nov 2023 also need **12 testers opted in to a
closed test for 14 continuous days** before production access opens. Plan for
that: it is the long pole, not the build.

---

## 1. Create the upload key (once, and back it up)

```bash
cd PDFMaster
keytool -genkeypair -v \
  -keystore pdfmaster-upload.jks \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -alias pdfmaster
```

It asks for a password and a name/organisation. Then point the build at it:

```bash
cat > keystore.properties <<EOF
storeFile=pdfmaster-upload.jks
storePassword=<the password you just set>
keyAlias=pdfmaster
keyPassword=<the same password unless you set a different key password>
EOF
```

`keystore.properties` and `*.jks` are in `.gitignore` and must stay out of the
repo. Back both up somewhere you will still have in five years — a password
manager entry plus an encrypted copy in cloud storage. Play's App Signing means
a lost *upload* key can be reset by support, but only if you still control the
account; treat it as unrecoverable and you will never be caught out.

---

## 2. Build the release bundle

```bash
./gradlew clean :app:bundleRelease
```

Output: `app/build/outputs/bundle/release/app-release.aab` — this is what Play
takes. (An APK, `:app:assembleRelease`, is only for sideloading and testing.)

Sanity-check it before uploading:

```bash
./gradlew test                                   # unit tests must pass
./scripts/run.sh --release                       # install the signed build and click through it
```

Verify the signature is yours, not a debug key:

```bash
$ANDROID_HOME/build-tools/37.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

**Bump `versionCode` in `app/build.gradle.kts` before every upload.** Play
rejects a repeated code. `versionName` is what users see ("1.0", "1.1").

---

## 3. Create the app in Play Console

**All apps → Create app**

| Field | Value |
|---|---|
| App name | IntelliPDF |
| Default language | English (United States) |
| App or game | App |
| Free or paid | Free (this cannot be changed to paid later) |

Then work down the **Dashboard** checklist. The answers that matter for this app:

**App access** — All functionality is available without restrictions. No login
exists, so there are no credentials to provide.

**Ads** — No, this app does not contain ads. (True, and enforced: there is no ad
SDK in the dependency list.)

**Content rating** — fill in the questionnaire. Category: *Utility*. Every
content question is "no". Expect Everyone / PEGI 3.

**Target audience** — 13+ (or 18+ if you would rather stay clear of the extra
families-policy requirements entirely). Not designed for children.

**Data safety** — the short version of this app's answers:

- Does your app collect or share any user data? → **No**
- Is all user data encrypted in transit? → n/a (nothing is transmitted)
- Do you provide a way for users to request data deletion? → n/a; users delete
  files in the app, and uninstalling removes everything

This is a genuine "no", not a shortcut: the manifest has no `INTERNET`
permission, so the app cannot transmit anything even by accident. If a future
version adds a network call, this section must change with it.

**Government apps** — No. **Financial features** — None. **Health** — No.

---

## 4. Listing copy

**App name** (30 chars max)

```
IntelliPDF
```

**Short description** (80 chars max)

```
Turn photos into a PDF. Free, no ads, nothing leaves your phone.
```

**Full description**

```
IntelliPDF does two things and does them fast: it turns your photos into a PDF,
and it opens PDFs for reading.

MAKE A PDF FROM PHOTOS
• Shoot pages with the camera or pick images already on your device
• Adjust the four corners of every page by hand, so a photo taken at an angle
  comes out square
• Drag pages into any order, remove one, or add more at any time
• Page numbers in the app are arranging guides — they are never printed into
  the file you export
• Choose A4, Letter or the photo's original shape, and pick a quality

READ ANY PDF
• Opens instantly, swipe from page to page
• Tap once to clear the screen and read the page on its own
• Jump to any page from a grid
• Picks up where you left off

WHAT IT DOES NOT DO
• No ads. Nothing blinks, nothing interrupts.
• No account. Nothing to sign up for.
• No uploads. The app has no internet permission at all, so your documents
  cannot leave the device even by mistake.
• No tracking, no analytics.
• No photo library scanning — the app only ever sees the images you hand it.

Everything works in airplane mode, because none of it needs a network.

Free, with no paid tier and no watermark.
```

**Category**: Productivity. **Tags**: PDF, scanner, documents.
**Contact email**: your support address (required and shown publicly).

**Graphics** — upload straight from `store/out/`:

| Asset | File | Requirement |
|---|---|---|
| App icon | `icon-512.png` | 512×512 PNG, 32-bit |
| Feature graphic | `feature-1024x500.png` | 1024×500 |
| Phone screenshots | `screenshot-1-hero.png` … `screenshot-5-privacy.png` | 2–8 needed, 1080×1920 |

Re-render them any time with `./store/render.sh`.

---

## 5. Release track order

1. **Internal testing** — up to 100 testers by email, live in minutes. Do this
   first, every time.
2. **Closed testing** — needed for the 12-testers-for-14-days requirement on
   personal accounts. Recruit twelve real people, have them install and keep it
   installed for the full fourteen days.
3. **Production** — Release → Production → Create new release → upload the
   `.aab` → write release notes → roll out. First review usually takes a few
   hours to a few days; later updates are faster.

Start production at a **20% staged rollout**, watch the crash rate in Android
vitals for a day, then go to 100%.

---

## 6. Privacy policy

Play requires a URL even when nothing is collected. Host this text anywhere
(GitHub Pages, a Notion page, your own site) and paste the link into the
listing:

```
IntelliPDF — Privacy Policy
Last updated: <date>

IntelliPDF does not collect, transmit, store or share any personal data.

The app has no internet permission. It cannot send your documents, photos or any
other information anywhere, and it contains no advertising, analytics or
tracking of any kind.

Photos you choose and PDFs you create are stored only on your device, in the
app's own storage. Deleting a file in the app removes it. Uninstalling the app
removes everything it holds.

The camera is used only while the camera screen is open, and only to capture the
pages you photograph. Images you pick are read through the system photo picker,
which gives the app access to the specific images you select and nothing else.

Contact: <your support email>
```

---

## 7. Planning ahead: going paid later without getting blocked

The app launches free and collects nothing. The plan is to add a **lifetime
membership** once there is a user base, paid by UPI through Cashfree or Razorpay,
with sign-in by Google account or phone number.

Play will not object to any of that **if the declarations move with the app**.
What gets apps removed is a listing that says one thing while the binary does
another. Keep these five straight and you are fine.

### 7.1 Declare it in the right order

The order matters, because Play compares the app against what you last declared:

1. Ship the free version. Data safety says **no data collected** — true today,
   since the app has no `INTERNET` permission at all.
2. Build the paid features and the backend. **Do not ship them yet.**
3. Update, in this order: privacy policy on the website → Data safety form in
   Play Console → store listing text → *then* upload the build that collects data.
4. Roll the paid version out to a closed track first and read the reviews before
   production.

Never ship a binary that collects more than the current Data safety form admits.
That single mistake is the usual cause of a removal.

### 7.2 Free stays free

`Feature` in `:core:billing` lists what may sit behind the unlock. Nothing that
shipped free may ever be added to it. The first-run screen promises "Free, all of
it — no trial, no pro tier, no watermark", and the listing repeats it. Charge for
capability you add later (OCR, merge/split, password protection, batch export),
never for capability you take back.

### 7.3 Taking UPI money the sanctioned way

Selling a digital unlock inside the app normally requires Google Play Billing.
The route that lets Cashfree/Razorpay take UPI legitimately is **User Choice
Billing**, available in India: your provider is offered *alongside* Play Billing
and Google's fee drops by 4% (11% instead of 15%). You must enrol before shipping
it, and you take on GST, refunds, chargebacks and payment support.

Selling on the website instead is allowed, but **anti-steering** rules mean the
app may not link to it or mention it. Verify the current policy before building —
this area has moved repeatedly (CCI in India, the Epic ruling in the US).

### 7.4 What the paid build changes

| Thing | Before | After |
|---|---|---|
| Permissions | `CAMERA` only | `CAMERA` + `INTERNET` |
| Data safety | No data collected | Phone or email, purchase history |
| Privacy policy | "collects nothing" | account data, payment provider named |
| `/data-deletion` page | "no account exists" | real account-deletion route |
| Listing + screen 01 | "no account" | corrected wording |
| Documents | Never leave the device | **Still never leave the device** |

That last row is the one to protect. Entitlement calls carry an auth token and
nothing else — no page image, no file name, no document content. It stays true
after monetisation, and it stays the reason people choose this app.

### 7.5 Account deletion is mandatory once accounts exist

The moment you have sign-in, Play requires an in-app way to delete the account
*and* a web route to request deletion. Both must be live in the same release that
introduces sign-in — build them with the login screen, not after.

The engineering plan lives in `CLAUDE.md` under **"Going paid"**; `:core:billing`
already holds the seam, so the app side is additive.

## 7b. Selling the editor: the in-app product (do this once)

**Play Billing Library 8.0.0 or newer is mandatory.** Play rejects a release
built against 7.x at upload with "must update to at least version 8.0.0". The
version lives in `gradle/libs.versions.toml` (`billing = "8.0.0"`). Note that
8.x changed `queryProductDetailsAsync` to hand back a `QueryProductDetailsResult`
rather than a bare list — that is already handled in `PlayBillingPurchases`.


The app sells one thing, per document saved from the editor: product id
`export_edited_document`, ₹9 in India. Nothing in the app hard-codes a price —
it asks Play and shows what Play says, in the viewer's own currency.

**Play has to see a build that can sell before it lets you create a product.**
So the order is: upload first, create the product second.

1. **Upload a build containing the billing library** to any track — Internal
   testing is fine and takes minutes. `dist/IntelliPDF-1.3.0-release.aab` is
   that build. Until this is done, the In-app products page refuses to create
   anything.
2. **Play Console → your app → Monetise with Play → Products → In-app
   products → Create product.**
   - **Product ID**: `export_edited_document` — this must match
     `PricingCatalog` exactly and **can never be changed or reused**.
   - **Name**: "Save edited document" (shown on Google's payment sheet).
   - **Description**: "Save this edited PDF to your phone."
   - **Price**: set India to **₹9**, then use *Set prices for other countries*
     so Google converts and rounds the rest. Google handles local tax.
   - **Save**, then **Activate**. An inactive product cannot be bought.
3. There is **no "consumable" switch in the Console**. Every in-app product is
   a one-time product; what makes it repeatable is the app calling
   `consumeAsync` after each purchase, which `PlayBillingPurchases` does. That
   is the whole difference between pay-as-you-go and a one-off unlock.

### The licensing key, and where it lives

Receipts are checked against your app's public key before a credit is granted.

1. **Play Console → your app → Monetise with Play → Monetisation setup.**
2. Under **Licensing**, copy the **Base64-encoded RSA public key** — one long
   line beginning `MII…`. (On older Console layouts it sits under *Development
   tools → Services & APIs*.)
3. Paste it into `PLAY_PUBLIC_KEY` in
   `app/src/main/kotlin/app/pdfmaster/PdfMasterApp.kt`:

   ```kotlin
   private val PLAY_PUBLIC_KEY: String? = "MIIBIjANBgkqhkiG9w0BAQEFAAOC…"
   ```

   It is a *public* key: safe in the repository and safe in the APK. Without
   it the app still works, but it trusts any receipt it is handed — never ship
   a release that way.

### Testing a purchase without paying

A sideloaded APK can show the paywall but can never complete a purchase: Play
only sells to a build it installed itself.

1. **Play Console → Settings (account level) → License testing** → add the
   Google accounts that should get free test purchases.
2. Upload the bundle to **Internal testing**, add the same accounts as
   testers, and install through the opt-in link on a device signed in with one
   of them.
3. Buying now shows Google's test card and completes without charging. The app
   consumes the purchase, so the same account can buy it again immediately —
   which is exactly what you want to test.
4. Check the pending path too: choose a UPI method and leave it unapproved.
   Nothing should unlock until the payment actually settles.

### Store answers that change once this ships

- **Store listing** gains the "In-app purchases" label automatically.
- **Data safety**: the app still collects nothing. The purchase is between the
  user and Google, and the only thing the app ever sees is a product id and a
  purchase token, kept on the device. If a backend is added later — for
  cross-device credits or for Cashfree — this answer must be revisited.
- **Listing copy** must stop implying everything is free. Reading, scanning,
  converting, cropping, reordering and exporting scans stay free; saving an
  edited document costs ₹9.

## 8. Releasing an update

```bash
# 1. bump versionCode (and versionName if users should see a change)
# 2.
./gradlew test :app:bundleRelease
# 3. upload app/build/outputs/bundle/release/app-release.aab to a track
```

Keep the invariants intact while you do it: no network permission, no ads, no
page numbers in exported files. They are the whole pitch on the store listing,
and `PageSurfaceContractTest` and `PdfPageGeometryTest` exist to keep the last one
honest.
