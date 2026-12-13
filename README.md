<div align="center">

<img src="docs/media/hero.jpg" alt="Nova Club on Android: the home screen, the moon-phase booking calendar, and membership tiers" width="860">

# Nova Club

**A members' app for Novacane Studios, where every day is a moon.**

[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)](https://developer.android.com/compose)
[![Material 3](https://img.shields.io/badge/Material-3-757575?logo=materialdesign&logoColor=white)](https://m3.material.io)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Tests](https://img.shields.io/badge/tests-JUnit-2EA44F)](#tests)
[![Nova suite](https://img.shields.io/badge/part%20of-nova--suite-B026FF)](https://github.com/tuniveza/nova-suite)

</div>

---

Nova Club is an Android app for the studio's members.\
Its booking calendar treats booking as astronomy.\
A **full moon** means a day is wide open.\
A **crescent** means it's filling up.\
A **new moon** means it's fully booked.\
Each day opens as an orbit from 10am to 11pm.\
You drag your session along it.\
The calendar follows the studio's real bookings live.\
They come through [Nova Bot](https://github.com/tuniveza/nova-bot)'s `/club/busy` feed.\
It celebrates on screen when a booking lands.\
It celebrates when a time frees up, too.

> **Status:** an active prototype.\
> The calendar, sync, membership screens and deals work.\
> Sound works too.\
> Checkout isn't connected yet.\
> So "Book and pay" re-checks the time and says so.\
> It doesn't take a booking.

## What it does

- **CosmicCalendar** (`NovaCalendar.kt`):\
  A month where each day is a moon.\
  Each moon is lit by how open that day is.\
  That is, open for the session you've set up.
- **DayOrbit**: one day's opening hours as an orbit.\
  Bookings are dark blocks.\
  The Hybrid Loop setup time is shown too.\
  Your session is a glowing bar.\
  Tap or drag it to a free time.
- **Session builder**: dry hire or engineered, and hours.\
  Also Hybrid Loop, and the price for your tier.\
  Just before "Book and pay" it reads the calendar again.\
  So it can't offer a time that's just been taken.\
  If needed, it slides to the nearest free time.
- **Live calendar sync** (`NovaSync.kt`, `NovaBooking.kt`):\
  The studio's busy times, from Nova Bot's Worker.\
  They hold no names, only times.\
  Google Calendar free/busy runs alongside as a back-up.\
  On the Book screen it checks every second.\
  Elsewhere it checks every few seconds.\
  It remembers what it saw.\
  So it celebrates bookings made while the app was closed.\
  It does that when the app opens.
- **Membership** (`NovaData.kt`):\
  Non-member, Base Syndicate, Pro Engineer, Elite Club.\
  It has a membership card and a tier picker.
- **Deals and notifications** (`NovaNotifications.kt`):\
  A flash-sale deal carousel.\
  Custom notifications.
- **Mixes**: order a mix.\
  Keep track of drafts and revisions.
- **Tap to Pay** (`TapToPayActivity`, `NovaTapToPay.kt`):\
  The phone takes card payments.\
  The client taps their card on the phone.\
  It works through Stripe Terminal.\
  It uses Nova Bot's `/club/terminal/…`.\
  Open it from the **Tap to Pay** pill on Home.\
  Debug builds use Stripe test mode.\
  They use the simulated reader.\
  **Run full test** checks a £1.00 payment end to end.\
  It checks a declined card too (no real money).\
  Release builds are test mode too, at first.\
  Build them with `novaclub.terminalKey` to change that.\
  That key goes in `local.properties`.\
  It is the same as `CLUB_TERMINAL_KEY` on Nova Bot.\
  Then they take real money.
- **Sound** (`NovaSound.kt`): a quiet ambient loop.\
  Soft effects for taps, switches and bookings.\
  All of them are made from scratch.\
  `tools/make_sounds.py` makes them.\
  Both can be turned off.
- **Works without any setup.**\
  With no Worker address and no Google key, it still works.\
  It shows built-in sample bookings.

## Screenshots

<table>
  <tr>
    <td width="40%" align="center"><img src="docs/media/book-demo.gif" alt="Animated demo of the Book screen: picking days on the moon calendar and dragging a session along the day's orbit" width="320"></td>
    <td width="60%" align="center"><img src="docs/media/book.jpg" alt="The Book screen: moon calendar, day orbit, hours, Hybrid Loop and the price" width="300"><br><sub>Book: the moon calendar.</sub><br><sub>The day's orbit and the price.</sub></td>
  </tr>
</table>

<p align="center">
  <img src="docs/media/mixes-and-deals.jpg" alt="The Mixes screen with drafts, and the Deals carousel" width="560"><br>
  <sub>Mixes and Deals.</sub><br>
  <sub>All screenshots use the built-in sample bookings.</sub>
</p>

## How it works

```mermaid
flowchart LR
    subgraph App[Nova Club · Android]
      UI[Compose screens<br/>NovaScreens.kt] --> CAL[CosmicCalendar + DayOrbit<br/>NovaCalendar.kt]
      CAL --> LOGIC[Booking logic<br/>NovaBooking.kt]
      SYNC[NovaSync.kt] --> LOGIC
    end
    SYNC -->|GET /club/busy| NB[Nova Bot Worker]
    SYNC -.->|free/busy back-up| GC[Google Calendar API]
    NB --> AC[Acuity, or Nova Bot's<br/>own bookings]
```

- **`NovaBooking.kt`** is the calendar's brain.\
  It knows days in London time, and studio hours.\
  It knows busy blocks, and which sessions fit.\
  It's plain Kotlin with no screen code.\
  So it's unit-tested on its own.
- **Where bookings come from** (`availabilitySource()`):\
  If `STUDIO_WORKER_URL` is set: Nova Bot's Worker.\
  Google Calendar then runs alongside.\
  Otherwise Google Calendar on its own, if it's set up.\
  Otherwise the sample bookings.
- **Privacy:** the Worker sends only times, never names.\
  Share the Google calendar as free/busy only.\
  In Google Calendar that is called:\
  "See only free/busy (hide details)".

## Run it locally

1. Open the folder in [Android Studio](https://developer.android.com/studio).\
   Let Gradle sync.\
   Or build from the command line:

   ```sh
   ./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
   ./gradlew :app:installDebug         # onto a connected phone or emulator
   ```

2. Run it on a phone or emulator.\
   It needs Android 8.0 (API 26) or newer.\
   Tap to Pay needs Android 13 and NFC.

It builds and runs with no keys at all.

## Configuration

Settings for one machine live in **`local.properties`**.\
Git ignores that file.\
Android Studio creates it with your SDK path.\
Add any of these lines yourself:

```properties
# Optional: the Google Calendar API key used for the free/busy back-up.
# Restrict it to the Calendar API and this app's package and signing certificate.
novaclub.googleCalendarApiKey=YOUR_KEY
```

The key reaches the code as:\
`BuildConfig.GOOGLE_CALENDAR_API_KEY`.\
See `app/build.gradle.kts`.\
Leave it out and the app skips Google Calendar.

Other settings are constants at the top of `NovaBooking.kt`:

- `STUDIO_WORKER_URL`:\
  Nova Bot's Worker, which serves `/club/busy`.\
  Blank: Google Calendar only, or the sample bookings.
- `GOOGLE_CALENDAR_ID`:\
  The studio calendar's ID.\
  It is shared as free/busy only.
- `CALENDAR_SYNC_SECONDS`, `CALENDAR_SYNC_FAST_SECONDS`,\
  `CALENDAR_SYNC_RETRY_SECONDS`:\
  How often the calendar is checked.
- `GOOGLE_CALENDAR_REUSE_SECONDS`:\
  How long a Google Calendar answer is reused.

Membership tiers, prices and sample data are in `NovaData.kt`.

**Release signing:** no keystore or signing config is committed.\
Keep your keystore and its passwords outside the repo.\
Or keep them in an ignored `keystore.properties`.

## Tests

```sh
./gradlew :app:testDebugUnitTest
```

`BookingLogicTest.kt` has 17 tests.\
They cover the booking logic in `NovaBooking.kt`:

- which sessions fit around bookings and Hybrid Loop;
- start times, and how open a day is;
- London time, and late sessions across midnight;
- spotting new bookings, cancellations and moves;
- the Worker winning over an older Google Calendar copy.

`TapToPayLogicTest.kt` covers Tap to Pay's amounts.\
It also checks that debug builds only take test money.

`TapToPayFullTest.kt` runs the whole Tap to Pay test.\
It runs on a connected phone, against the real Nova Bot.\
It uses Stripe test mode with the simulated reader.\
It needs `STRIPE_TEST_SECRET_KEY` on Nova Bot:

```sh
./gradlew :app:connectedDebugAndroidTest
```

## Project layout

```
app/src/main/java/uk/co/novacane/novaclub/
  MainActivity.kt        entry point: theme and notification channels
  NovaScreens.kt         the screens: Home, Book, Mixes, Club, Deals
  NovaCalendar.kt        CosmicCalendar and DayOrbit, drawn on canvases
  NovaBooking.kt         booking logic and the calendar sources (Worker, Google, sample)
  NovaSync.kt            keeping in step with the studio calendar, and the celebration
  NovaData.kt            membership tiers, deals and sample data
  NovaNotifications.kt   notification channels and custom notifications
  NovaEffects.kt         animations and cosmic effects
  NovaSound.kt           ambient loop and sound effects
  NovaTheme.kt           colours, fonts (Jost, Source Code Pro) and the Material 3 theme
app/src/main/res/raw/    the generated sounds (OGG)
app/src/test/            unit tests
tools/make_sounds.py     makes the sounds from scratch
docs/media/              README images
```

## Part of the Nova suite

- [nova-suite](https://github.com/tuniveza/nova-suite):\
  The Nova suite: an overview of every project.
- [nova-bot](https://github.com/tuniveza/nova-bot):\
  The website chat assistant, booking card and Nova Hub.\
  It serves `/club/busy`.
- [nova-agent](https://github.com/tuniveza/nova-agent):\
  Browser helper that does jobs in Acuity's admin pages.
- **[nova-club](https://github.com/tuniveza/nova-club)**:\
  This repo: the members' Android app.
- [nova-calendar](https://github.com/tuniveza/nova-calendar):\
  A cosmic calendar of note cards and day cards.
- [nova-notes](https://github.com/tuniveza/nova-notes): Nova Notes (in progress).
- [nova-observatory](https://github.com/tuniveza/nova-observatory):\
  A dashboard of every project.\
  It has screenshots and video.

## Licence

All rights reserved — Novacane Studios.\
The bundled fonts are Jost and Source Code Pro.\
They keep their own SIL Open Font Licence.
