package com.rk.betanalyst.v2

/**
 * Maths and wording of the photo from this phone (docs/v2/mobile/PHOTO.md). Pure Kotlin, unit tested on the JVM.
 *
 * The photo never leaves the phone: it is read through the Android Photo Picker (no storage or camera permission), cut to a centred
 * square, scaled to [OUT_SIZE], drawn through a circle mask and saved in the app's private no-backup folder. Only the picture the
 * person sees on this phone changes; other people still see the preset avatar_id.
 */
object PhotoMath {
    const val OUT_SIZE = 256
    /** Decoding stops at the first power of two that keeps the shorter side at least this large, so a 50 MP photo is never fully in memory. */
    const val DECODE_MIN_SIDE = OUT_SIZE * 2

    /** A square cut out of the source: top-left corner and side length, in source pixels. */
    data class Square(val x: Int, val y: Int, val side: Int)

    /** The largest centred square of a [w] x [h] image. Zero or negative sizes give null. */
    fun centreSquare(w: Int, h: Int): Square? {
        if (w <= 0 || h <= 0) return null
        val side = minOf(w, h)
        return Square((w - side) / 2, (h - side) / 2, side)
    }

    /** BitmapFactory `inSampleSize`: the largest power of two that still leaves the shorter side at least [DECODE_MIN_SIDE]; 1 for small images. */
    fun sampleSize(w: Int, h: Int, minSide: Int = DECODE_MIN_SIDE): Int {
        if (w <= 0 || h <= 0) return 1
        val shorter = minOf(w, h)
        var s = 1
        while (shorter / (s * 2) >= minSide) s *= 2
        return s
    }

    /** Degrees to rotate (clockwise) for an EXIF orientation value (1..8); mirrored values are treated as their plain rotation. */
    fun rotationFor(exifOrientation: Int): Int = when (exifOrientation) {
        3, 4 -> 180
        6, 5 -> 90
        8, 7 -> 270
        else -> 0
    }

    /** The saved file belongs to the account that was signed in when it was saved; a different or missing account must not show it. */
    fun ownerMatches(savedOwner: String?, currentUserId: String?): Boolean = !savedOwner.isNullOrEmpty() && savedOwner == currentUserId

    const val FILE_NAME = "profile_photo.png"
    const val OWNER_FILE = "profile_photo.owner"
}

/** Wording of Profile > Personalise (COPY C35). Plain sentences, read by the banned-word test. */
object PhotoText {
    const val BUTTON = "Use a photo from this phone"
    const val PRIVACY = "Only you see this photo, on this phone. It is not uploaded. Other players keep seeing the preset picture."
    const val REMOVE = "Remove photo"
    const val ON_NOW = "Your photo is shown on this phone."
    const val FAILED = "That photo could not be used. Try another one."
    const val SAVED = "Photo saved on this phone."
    const val REMOVED = "Photo removed."
    const val PRESETS_HEADING = "Picture other players see"
    const val PRESETS_NOTE = "Your first one shows your initials. People in your tournaments see the one you pick."
    const val NAME_HEADING = "Name"
    const val SIGNED_OUT = "Sign in to choose a picture and a name."

    val all: List<String> = listOf(BUTTON, PRIVACY, REMOVE, ON_NOW, FAILED, SAVED, REMOVED, PRESETS_HEADING, PRESETS_NOTE, NAME_HEADING, SIGNED_OUT)
}
