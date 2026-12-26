# Crazy E-Book

Student-friendly digital ebook storefront selling original coding guides, comics, 30-day plans, CUET prep, and self-improvement ebooks from ₹9 — with free sample PDFs and **instant automated UPI payment verification** powered by FamApp Payment Gateway.

**Live site:** [https://crazyebooksofficial.github.io/cb/](https://crazyebooksofficial.github.io/cb/)

## Key Features

- **Instant Automated UPI Payments (FamApp Gateway):**
  - Creates a dedicated `FAM_XXXXXXXX` payment session with a **5-minute countdown timer** and automatic **unique-paise (`+.01`) anti-mismatch protection** when two buyers pay the exact same amount.
  - Shows a dynamic UPI QR code, copyable UPI ID (`akki2009@naviaxis`, payee `Akash`), and direct **Open UPI App & Pay** launcher.
  - Polls order status every **3.5 seconds** with live status feedback (`Waiting for payment confirmation...`).
  - As soon as payment succeeds, the **Order Success screen** unlocks automatically and delivers private ebook **Open / Download** links immediately on screen and in **My Library** — no manual approval, no waiting, and no screenshot sending required.
- **Glassy Responsive Navigation Bar (12 Styles):**
  - Includes 4 custom liquid-glass styles inspired by Glassy Navigation Tabs V5, responsive on both desktop and mobile in light and dark themes:
    1. **Glass Pill Glow** (`glass-glow` — default)
    2. **Spotlight Beam** (`glass-spot`)
    3. **Liquid Wave Orb** (`glass-wave` — unified molded SVG + clipped backdrop blur)
    4. **Rising Bubble** (`glass-stem` — unified molded SVG + spring pop animation)
  - Plus 8 classic styles: **Classic**, **Glow underline**, **Floating pill**, **Compact**, **Icons only**, **Segmented**, **Square edges**, and **Floating dock**.
  - *(Note: `Raised centre` and `Notch` have been removed; browsers holding those values migrate automatically to `Glass Pill Glow`.)*
  - Configurable both per visitor in **Settings → Navigation bar** and site-wide as default in **Admin Portal → Website Management → Default Settings → Navigation bar**.
- **Clean Settings Experience:**
  - The retired **Cart background** setting has been removed across HTML, CSS, and JS.
  - Visitors can customize theme (light/dark), UI theme, font, text size, line spacing, background pattern, animations, glass effect, snow, cursor, sound, and navigation bar style.
- **Admin Portal (Triple-Click Logo):**
  - Protected via **Supabase Auth** (`crazyebooks.official@gmail.com`) — no admin passwords are ever stored in this repository.
  - Manage books, orders, visitors, verified reviews, coupons, scheduled offers, website themes, and site-wide defaults.
- **Private Ebook Delivery & Verified Reviews:**
  - Private PDF delivery URLs stay in Supabase `admin_store_private` and are returned only via `get_customer_purchase_items` once a purchase is verified `Paid` / `Approved`.
  - Verified purchaser reviews and AI/support chatbot (`site/js/chatbot.js`) stay synced with the automated payment flow.

## Repository Structure

- `index.html` — redirects cleanly to `new.html`.
- `new.html` — main storefront SPA, checkout flow, FamApp gateway client integration, Settings UI, and Admin Portal.
- `reader.html` & `sample.html` — ebook reader and sample viewer pages.
- `site/js/chatbot.js`, `site/js/hero-3d.js`, `site/js/pdfedit.js` — interactive assistant, 3D hero, and PDF tools.
- `supabase/functions/famapp-payment/index.ts` — secure Supabase Edge Function proxy for creating/checking/cancelling FamApp UPI gateway sessions and auto-approving verified Supabase purchases without exposing `FAMAPP_API_KEY`.

## FamApp UPI Payment Gateway Setup (Supabase Edge Function)

The live gateway runs at `https://famapp-gateway-46f4.onrender.com` (source: [`crazyebooksofficial/famapp-gateway`](https://github.com/crazyebooksofficial/famapp-gateway)).

Because `POST /api/orders` and `POST /api/webhook/notification` share the same `x-api-key`, the API key is **never** hardcoded in public frontend files. Configure it in **Supabase Edge Function Secrets** instead:

```powershell
supabase login
supabase link --project-ref ikrrdcyoeyzwedebgzbn
supabase secrets set FAMAPP_GATEWAY_URL="https://famapp-gateway-46f4.onrender.com" FAMAPP_API_KEY="YOUR_FAMAPP_API_KEY"
supabase functions deploy famapp-payment
```

### Gateway Flow Endpoints Used by `famapp-payment`

| Action | Gateway Endpoint | Auth | Purpose |
| --- | --- | --- | --- |
| `create` | `POST /api/orders` | `x-api-key` (server secret) | Creates a 5-min session using authoritative Supabase DB price + `uniquePaise: true` |
| `status` | `GET /api/orders/:orderId` | Public | Polled every 3.5s; on `PAID` (amount verified), updates Supabase purchase to `Paid` / `Approved` |
| `cancel` | `POST /api/orders/:orderId/cancel` | Public | Permanently cancels an active unpaid payment session |

## Admin Password Management

Admin sign-in uses **Supabase Auth**. To change the admin password, update the user `crazyebooks.official@gmail.com` directly inside **Supabase Dashboard → Authentication → Users** (project `ikrrdcyoeyzwedebgzbn`).

## Contact

- **Brand:** Crazy E-Book (by Akash)
- **Instagram:** [@crazyebooks.official](https://www.instagram.com/crazyebooks.official)
- **Telegram:** [@crazyebookofficial](https://t.me/crazyebookofficial)
- **Support Email:** `crazyebooks.official@gmail.com`
