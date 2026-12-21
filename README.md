# Flit

Offline file and app sharing for Android 10 and later.

## Get the app
Every push to `main` builds an APK and attaches it to a new entry under **Releases**.
Open the latest release on the phone, download `flit.apk` and allow the install.

## Use
1. Receiver: tap **Receive**. A QR code and a 4-digit code appear.
2. Sender: tap **Send**, choose apps or files, then scan the QR or type the code.
3. Receiver: tap **Accept**. Files are saved in `Download/Flit`; apps get an Install button.

## How it connects
The receiver creates a Wi-Fi Direct group (5 GHz where supported). The QR carries its details.
For code entry, the sender reads them over Bluetooth LE.

## Not built yet
Resume after a dropped link, parallel streams, nearby-phone list, hotspot fallback,
sending Flit itself to a phone that lacks it, and the full custom design.

## Before any public release
- The Bluetooth code path hands the connection details to any nearby phone that asks.
  Add a key exchange first. The receiver's Accept prompt stops unwanted files, but not snooping.
- Sign releases with a private key. Builds now use a test key kept in the build cache. If GitHub
  drops the cache (after about a week without builds), uninstall Flit once before updating.
