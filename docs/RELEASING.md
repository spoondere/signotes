# Releasing Signotes

Pushing a version tag builds the Android, Windows and Linux files and puts them in a **draft** release. Nothing is public until you publish the draft.

## Once: create the Android signing key

Every Android release must be signed with the same key. If you lose it, nobody can update without uninstalling first. Use the same key for Google Play later.

1. In a terminal, go to a folder **outside** the project and run the command below. `keytool` comes with the JDK. It asks you to choose a password.

   ```sh
   keytool -genkeypair -v -keystore signotes-release.p12 -storetype PKCS12 -alias signotes -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Back up the file and its password in two safe places, such as a password manager and an offline drive.
3. Copy the key as text. In PowerShell, from the same folder:

   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\signotes-release.p12")) | Set-Clipboard
   ```

4. On GitHub, open the repository's **Settings → Secrets and variables → Actions** and add two repository secrets:

   | Name | Value |
   |---|---|
   | `ANDROID_KEYSTORE_BASE64` | the text you just copied |
   | `ANDROID_KEYSTORE_PASSWORD` | the password you chose |

Never commit the key, and never paste it or its password into an issue or a chat.

## Every release

1. Raise `VERSION` in `shared/src/commonMain/kotlin/app/signotes/AppInfo.kt`, and match it in `iosApp/Configuration/Config.xcconfig`.
2. Add the changes to `CHANGELOG.md`.
3. Commit, push, and wait for the **Build** check to pass.
4. Tag that commit with `v` and the version, for example `v1.2.3`, and push the tag. The build stops if the tag and `AppInfo.kt` differ.
5. When **Release** finishes, open the draft on the Releases page. Install the files on real devices and check that an update keeps existing notes.
6. Edit the notes and publish. Releases are marked as pre-releases until you untick that.

## Moving from a development build

A copy installed from Android Studio is signed with a debug key, so the release APK can't replace it. **Uninstalling deletes the notes on that device.** First finish a OneDrive sync *and* export everything (**Settings → Export and import**) to somewhere outside the app. Then uninstall, install the release and restore.
