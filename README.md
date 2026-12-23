# KnotLocate

KnotLocate is a small web browser for Android that controls what location websites get from your phone. Instead of
your exact position, a site can be given a blurred one, a fixed place you choose, or nothing.

**This is an early version.** Expect rough edges, and do not rely on it where a mistake would put you at risk.

## What it does today

- Asks before a site may have your location, and asks again before it may have your real one.
- Lets you choose a level for each site: Low (within about 200 m), Medium (blurred by about 500 m), High (blurred by
  about 2 km), a fixed location, your real location, or pause protection.
- Refuses location requests from frames embedded in a page.
- Removes location tags from photos before a website receives them. Videos are not changed.
- Has tabs, incognito tabs, history, start-page shortcuts, downloads, sharing, text size, desktop site, dark mode and clearing of browsing data.
- Loads pages over HTTPS only, and asks before a site may use the camera, microphone or protected (DRM) video.
- Can be set as your default browser.

It runs on Android 7.0 and newer and relies on Android System WebView, so keep that up to date.

## What it does not do

KnotLocate changes what the browser's location feature reports. It does not hide your IP address, from which a website
can still estimate roughly where you are. It is not a VPN and does not make you anonymous. It has no effect on other
apps.

## Known limitations

- **Videos keep their location.** Only photos have location tags removed. A video you upload may still say where it was
  recorded.
- **Older web library.** The settings and help screens use jQuery Mobile 1.4.5, which is no longer maintained.
- **Downloaded dependencies are not verified.** The build does not check the checksums of the libraries it downloads
  (the Gradle distribution itself is checked).
- **Downloads have edge cases.** If a site redirects a download somewhere else on the second request, that other server
  could receive your cookie for the first address. Very large files created inside a page can crash the app.

## Privacy

Your settings, history and shortcuts stay on your device. There are no accounts, no KnotLocate server, no cloud sync
and no analytics.

Using a browser still means talking to other services:

- Websites you visit receive what any browser sends them, plus the location you allow.
- Words typed in the address bar that are not an address are searched with Google.
- The maps in the settings load their pictures from OpenStreetMap.
- Android System WebView may use Google Safe Browsing to warn about dangerous sites.

## Build a debug version

No signing files are needed. You need:

- JDK 17
- Android SDK with platform 36 and build-tools 36.0.0

The included Gradle wrapper downloads the right Gradle version (8.11.1) and checks it, so you do not need to install
Gradle.

Point the build at your SDK, either with the `ANDROID_HOME` environment variable or with a `local.properties` file
containing `sdk.dir=/path/to/Android/sdk`. Then run (on Windows use `gradlew.bat`):

```bash
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. To run the unit tests:

```bash
./gradlew :app:testDebugUnitTest
```

## Release signing

Release signing files are never committed to this repository. To sign your own release builds, create your own key,
copy [keystore.properties.example](keystore.properties.example) to `signing/keystore.properties` and fill it in. The
`signing/` folder is ignored by Git.

## Security

To report a vulnerability, see [SECURITY.md](SECURITY.md).

## Credits

KnotLocate builds on [Location Guard](https://github.com/chatziko/location-guard), the browser extension by the
Location Guard contributors, which protects location by adding carefully chosen noise to it (geo-indistinguishability).
KnotLocate is a separate project and is not endorsed by them.

App name and guidance: [Ehsaan Fayaz Shah](https://github.com/EhsaanFayazShah). He named KnotLocate and helped shape
its concepts and direction.

## License

KnotLocate is licensed under the [GNU General Public License v3.0](LICENSE). Bundled third-party software keeps its
own license: see [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
