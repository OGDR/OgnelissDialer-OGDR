# Changelog

## 2026-12-22
- Renamed the contacts and messaging app drawer switch.
- Enabled the switch by default on fresh installs.
- Added MMS Content-Transfer-Encoding decoding for Base64 and quoted-printable content.
- Added handling for quoted-printable soft line breaks.
- Added and ran targeted MMS parser tests for the supported transfer encodings.

##December 21, 2026##

### Performance and responsiveness
- Optimized MMS part loading by batching provider queries in groups of up to 400 messages.
- Optimized MMS address loading with batched provider queries.
- Added individual-query fallbacks when batch loading fails or an individual MMS has no matching batch result.
- Preserved existing SMS/MMS message data, attachments, addresses, and message ordering.
- Adjusted conversation list animation timing:
  - Enter: 100 ms
  - Exit: 75 ms

### MMS investigation
- Investigated missing MMS content and tap-to-download links.
- Tested the same message in Ogneliss Dialer, Cinnamon, and Google Messages.
- All three showed unavailable or missing content for the affected message.
- Current evidence points toward a problem with the MMS itself or its availability through Android's MMS provider, rather than an Ogneliss-specific display issue.
- No further MMS rendering changes made. Further investigation deferred until a valid MMS can be tested.

### Status
- MMS batch-loading and fallback changes applied.
- Missing MMS link issue remains unresolved and is not considered an Ogneliss bug yet.
- No additional changes to MMS handling planned until further evidence is available.

## 2026-12-20

### Changed
- Updated the About screen's **Source code** link to point to the OGDR GitHub repository: https://github.com/OGDR/OgnelissDialer-OGDR

### Verified
- Successfully completed the debug build.

## [1.0.0-OGDR] - 2026-12-19

### Initial OGDR Release

First OGDR-maintained release of Ogneliss Dialer.

### Added

- Added an independent **In-call keypad sounds** setting under Settings → Calls → During call.
- The new setting is enabled by default.
- Added persistent storage for the in-call keypad sound preference.
- Added independent control of audible keypad feedback during calls.
- Preserved actual DTMF signal transmission when local keypad sounds are disabled.

### Existing Features

- Phone dialer and in-call interface.
- Contacts management.
- SMS messaging.
- Built-in spam protection.
- Fake incoming call feature.
- System theme support.
- SMS backup and restore.
- Call log backup/export.

### Planned

- Add call log restore functionality. Call log backup/export is already available, but a restore option has not yet been found in the application settings.
- Further improvements and maintenance for OGDR compatibility.
