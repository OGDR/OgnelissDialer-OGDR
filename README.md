# Ogneliss Dialer — OGDR

An OGDR-maintained fork of [Ogneliss Dialer](https://github.com/oedante/OgnelissDialer), an open-source Android Phone, Contacts, and SMS application.

This fork preserves the original project's foundation while introducing additional features and improvements for the OGDR Android ROM project.

## Features

- Phone dialer and in-call interface
- Contacts management
- SMS messaging
- Built-in spam protection
- Fake incoming call feature
- System theme support
- SMS backup and restore
- Call log backup/export
- Dialer service-code support

## OGDR Modifications

Additional development in this fork includes:

- **In-call keypad sounds:** Independent setting to enable or disable audible keypad feedback during calls.
- **Default enabled:** The in-call keypad sound setting is enabled by default.
- **DTMF preservation:** Disabling local keypad sounds does not disable DTMF tones transmitted to the telephone network.
- **Call log restore:** Call log backup/export is already available in the application. However, I have not found an option to restore a previously exported call log in the settings. Adding call log restore is planned for a future update.

More improvements may be added as development continues.

## Development

This project is developed primarily for the OGDR Android ROM and the Motorola Moto G 5G (2025), XT2513-1.

The goal is to maintain a practical, lightweight, and privacy-conscious Phone, Contacts, and SMS application.

## Building

Requirements:

- Android SDK
- JDK 17
- Git

Build a debug APK:

```bash
ANDROID_HOME="$HOME/Android/Sdk" \
JAVA_HOME=/usr/lib/jvm/java-17-openjdk \
PATH=/usr/lib/jvm/java-17-openjdk/bin:$PATH \
./gradlew assembleDebug
```

The resulting APK is located in:

```text
app/build/outputs/apk/debug/
```

## License

This project is distributed under the **Apache License 2.0**.

The original Ogneliss Dialer copyright notices and attribution are retained. OGDR modifications should be clearly identified in the relevant source files.

See [LICENSE](LICENSE) and [NOTICE](NOTICE).

## Upstream

Original project:  
https://github.com/oedante/OgnelissDialer

This repository is an independently maintained fork. It is not the official upstream repository.
