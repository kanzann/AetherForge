# Building Aether Forge

1. Install [Android Studio](https://developer.android.com/studio).
2. Download this repository (green **Code** button, then **Download ZIP**) and unzip it.
3. In Android Studio choose **Open** and pick the unzipped folder. Let it finish syncing.
4. Choose **Build > Build App Bundle(s) / APK(s) > Build APK(s)**.

## What is different from the official release

A build from this source is a separate app called **Aether Forge (custom)**, signed with
Android's debug key, so it can sit next to the official one. It checks this repository's
GitHub releases for updates. A few extras of the official release are not part of this
source; in a custom build they are switched off (see `app/src/custom/java/.../Extras.java`).

### Updates on a custom build

A custom build cannot update itself from the official release, because Android only lets an
app update with the same signing key. So when a new official version comes out, the custom
build downloads it and installs it as its own app, next to the custom one. Once it is in, a
window explains what happened, with buttons to open the official app, keep both, or delete
the custom copy. After that, the official app updates itself.

## Using your own server in the app

1. Make a text file ending in `.json`, like this (leave out what your server does not need):

   ```json
   {"baseUri": "https://your-server.example/", "password": "archive password", "apiKey": "your key"}
   ```

2. Copy it to the headset. In Aether Forge open the server **Setup**, press **Import config file**
   and pick it.

The imported server gets only the key and password from your file.
