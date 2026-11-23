package com.rk.betanalyst.v2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The person's own photo, for THIS phone only (owner decision 18 Nov; docs/v2/mobile/PHOTO.md).
 *
 * - Chosen with the Android Photo Picker: no storage or camera permission, no new manifest entry.
 * - Decoded at reduced size, centre-cropped, scaled to 256 x 256 and masked to a circle; the original is never copied. Re-encoding
 *   drops EXIF data such as location.
 * - Saved as one PNG in the app's private no-backup folder (not shared storage, not in cloud backup), with a small owner file holding
 *   the account id it belongs to. A different or missing account never shows it, and sign-out deletes both files.
 * - No network call anywhere in this file. Other players keep seeing the preset avatar_id.
 */
object LocalPhotoStore {
    private val _bitmap = MutableStateFlow<ImageBitmap?>(null)
    val bitmap: StateFlow<ImageBitmap?> = _bitmap.asStateFlow()

    private fun dir(context: Context): File = context.applicationContext.noBackupFilesDir
    private fun photoFile(context: Context) = File(dir(context), PhotoMath.FILE_NAME)
    private fun ownerFile(context: Context) = File(dir(context), PhotoMath.OWNER_FILE)

    /** Reads the saved photo if it belongs to the signed-in account; otherwise deletes it. Cheap enough to call on every profile refresh. */
    fun load(context: Context) {
        val photo = photoFile(context)
        if (!photo.exists()) { _bitmap.value = null; return }
        val owner = try { ownerFile(context).takeIf { it.exists() }?.readText()?.trim() } catch (e: Exception) { null }
        val current = try { SessionStore(context).load()?.userId } catch (e: Exception) { null }
        if (!PhotoMath.ownerMatches(owner, current)) { clear(context); return }
        if (_bitmap.value != null) return
        _bitmap.value = try { BitmapFactory.decodeFile(photo.path)?.asImageBitmap() } catch (e: Exception) { null }
    }

    /** Deletes the photo and its owner file and stops showing it. Called on sign-out and whenever no account is signed in. */
    fun clear(context: Context) {
        try { photoFile(context).delete() } catch (e: Exception) { }
        try { ownerFile(context).delete() } catch (e: Exception) { }
        _bitmap.value = null
    }

    /**
     * Reads the picked image at reduced size, the right way up, as a software bitmap. Android 9+: ImageDecoder (reads HEIC/HEIF from
     * Samsung cameras and applies the EXIF rotation itself). Older: BitmapFactory with inSampleSize and the EXIF rotation applied here.
     * The bounds pass of BitmapFactory always returns null (only the sizes are filled in); the first version treated that null as
     * "unreadable", so every photo failed with "That photo could not be used".
     */
    private fun decodeUpright(context: Context, uri: Uri): Bitmap? {
        val cr = context.contentResolver
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            return try {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(cr, uri)) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val s = PhotoMath.sampleSize(info.size.width, info.size.height)
                    if (s > 1) decoder.setTargetSize(maxOf(1, info.size.width / s), maxOf(1, info.size.height / s))
                }
            } catch (e: Exception) { null }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } // returns null by design; fills the sizes
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = PhotoMath.sampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val degrees = try {
            cr.openInputStream(uri)?.use { PhotoMath.rotationFor(ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) } ?: 0
        } catch (e: Exception) { 0 }
        if (degrees == 0) return decoded
        val r = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
        if (r !== decoded) decoded.recycle()
        return r
    }

    /** Processes the picked image and saves it. Returns false (and changes nothing) if it cannot be read or nobody is signed in. */
    suspend fun save(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val userId = SessionStore(context).load()?.userId ?: return@withContext false
            val upright = decodeUpright(context, uri) ?: return@withContext false
            val sq = PhotoMath.centreSquare(upright.width, upright.height) ?: return@withContext false
            val out = Bitmap.createBitmap(PhotoMath.OUT_SIZE, PhotoMath.OUT_SIZE, Bitmap.Config.ARGB_8888)
            val shader = BitmapShader(upright, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val k = PhotoMath.OUT_SIZE / sq.side.toFloat()
            shader.setLocalMatrix(Matrix().apply { setScale(k, k); preTranslate(-sq.x.toFloat(), -sq.y.toFloat()) })
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
            val r = PhotoMath.OUT_SIZE / 2f
            Canvas(out).drawCircle(r, r, r, paint)
            upright.recycle()

            val tmp = File(dir(context), PhotoMath.FILE_NAME + ".tmp")
            tmp.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val target = photoFile(context)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) return@withContext false
            ownerFile(context).writeText(userId)
            _bitmap.value = out.asImageBitmap()
            true
        } catch (e: Exception) {
            false
        } catch (e: OutOfMemoryError) {
            false
        }
    }
}
