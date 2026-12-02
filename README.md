# Bundy

A bare-bones shift clock for Android. In shift / off shift, one tap, from the home screen.

- Home screen widget: one-tap IN / OUT with a live running timer
- Forgot to punch? "Set start/end time" on the main screen, or fix any shift in LOG
- Standard shift + work days, with a notification if you haven't clocked in or out on time
  (notification buttons let you clock in/out now, or backdate to the scheduled time)
- Reports: day / week / month / year totals, vs. expected hours
- Optional emailed weekly and monthly reports (Excel attached), sent by the app itself over SMTP
- Excel export of any date range, calendar log with editable days
- No account, no ads, no tracking. Data stays on the phone; the app only goes online to send the emails you turn on.

Named after Willard Bundy, who built the first mechanical time clock.

## Install

1. Open this repo's **Releases** page on your phone and download `Bundy.apk` from the `latest` release.
2. Open it and allow "install unknown apps" for your browser when asked.
3. Long-press the home screen, Widgets, Bundy.

Every push to `main` rebuilds and replaces the `latest` release. The APK is signed with a fixed key,
so a new build installs over the old one and keeps your data.
