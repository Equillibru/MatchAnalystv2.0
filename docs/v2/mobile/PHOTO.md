# Photo from this phone (18 Nov 2026)

Owner decision (PRD, 18 Nov 17:38): a photo from the device is allowed for THIS phone only. It is a deliberate, narrow exception to PRD
A2 "preset avatars only, no uploads". Nothing about A2 changes for anyone else: `profiles.avatar_id` stays a preset 1..64, and that is
the only picture other players ever see.

## What the person sees

Profile > `Personalise` (one sheet: photo, name, presets).

- Button `Use a photo from this phone`, with the line **"Only you see this photo, on this phone. It is not uploaded. Other players keep seeing the preset picture."**
- `Remove photo` appears while a photo is saved. A short line says `Your photo is shown on this phone.`
- The photo replaces the preset in the account circle of the title row and on the Profile screen, on this phone only.
- Choosing a preset still works and still changes what other players see; the local photo stays until `Remove photo`.

## How it works (all on the phone)

| Step | Detail |
| --- | --- |
| Choosing | Android system **Photo Picker** (`ActivityResultContracts.PickVisualMedia`, image only). No `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE`, no camera permission, no change to `AndroidManifest.xml`. On phones without the picker, androidx falls back to the system document picker, also without a permission |
| Reading | `ContentResolver.openInputStream(uri)`, decoded with `inSampleSize` (largest power of two that keeps the shorter side at least 512 px), so a 50 MP photo is never fully in memory |
| Turning | EXIF orientation applied (`PhotoMath.rotationFor`) |
| Cutting | Largest centred square (`PhotoMath.centreSquare`), scaled to **256 x 256**, drawn through a circle mask (`BitmapShader` + `drawCircle`), transparent corners |
| Saving | One PNG, `profile_photo.png`, in `Context.noBackupFilesDir` (the app's **private** storage, not shared storage, and excluded from cloud backup; `allowBackup` is also `false`). Beside it `profile_photo.owner` holds the account id the photo belongs to |
| Re-encoding | The original is never copied. The saved PNG has no EXIF block, so camera data such as location is dropped |
| Showing | `LocalPhotoStore.bitmap` (a state flow); `AvatarView(photo = ...)` draws it cropped to the circle |
| Removing | `Remove photo`; **sign-out** (Account, terms screen) calls `LocalPhotoStore.clear`; `ProfileStore.refresh` clears it when no account is signed in; and a different account never shows it (owner file check, then deletion). There is no account deletion screen in the app yet; when it is added it must call `LocalPhotoStore.clear(context)` (one line) |

## No network, no new permission

`LocalPhotoStore` and `PhotoMath` contain no HTTP code and nothing in the app reads the file for upload. `ProfileStore` still sends only
`display_name` and `avatar_id`. No new dependency, no new image host, `AndroidManifest.xml` unchanged. My model numbers are not involved.

## Privacy reasoning

1. A photo of a face is personal data. Keeping it on the phone means the app (and the server, and the other players) never hold it, so there is
   nothing to moderate, nothing to delete on request, and nothing to leak from the backend.
2. The Photo Picker gives the app only the one image the person picks, with no broad access to the gallery.
3. The privacy line is shown at the point of choosing, so nobody believes other players can see it.
4. Failure mode: if the phone is lost or the app data is cleared, the photo is gone. That is intended.

## Alternative for later (owner decision, not built): shared photos

If the owner later wants other players to see a custom picture, it needs a server side and a different risk class:

- upload to a private Supabase Storage bucket through a signed URL, size and type limits, server-side re-encode to a small square;
- **moderation** before anyone else can see it (automated image classification plus a report button and manual review), because a
  photo can show a minor, a third party or abusive content; PRD A2 chose presets exactly to avoid this;
- terms and privacy text (C28 / OQ-25) updated, a lawyer-reviewed privacy notice, deletion on account deletion and on request;
- storage, bandwidth and review cost; abuse handling.
Until then the local-only photo is the whole feature.

## Code and tests

`v2/PhotoMath.kt` (pure: square, sample size, orientation, owner check, wording), `v2/LocalPhotoStore.kt` (Android: decode, save, clear),
`ui/profile/AvatarView.kt` (`photo` parameter, `MyAvatar`), `ui/profile/ProfileScreen.kt` (`PersonaliseSheet`). Tests: `PhotoMathTest`
(centre square for landscape, portrait, square and odd sizes; 256 output and sample size for common camera sizes; orientation; owner
rule; wording). The decode, save and draw code itself was not run (no Android runtime in the agent workspace): see HANDOFF.md.
