# JVM provider source pipeline
Initial development inside Desktop Enhanced; can be moved to a separate repository later.
The source registry currently lists only the GPL-3.0 CloudStream SDK as a reference, not a third-party provider.
The watcher checks explicit public Git refs and compares the reviewed commit. It never clones or executes code,
changes pins, uploads credentials, or publishes packages. A changed ref requires license/source review,
port adaptation and tests. Approved source changes pushed to the development branch trigger the existing MSI CI.
The scheduled workflow will run hourly only once present on the default branch; until then the push-triggered
workflow runs on the development branch. Do not merge unreviewed upstream changes or run untrusted builds with secrets.
The sample is self-authored and uses the previously authorized Big Buck Bunny open media descriptor; it is not
a port of a third-party .cs3. Full CloudStream SDK/Android dependencies and dynamic provider updates are not implemented.
