package net.wzmn.wrappli.shell

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * A picture of the page that the user copies or shares: kept in the cache, and read only by the app
 * it was handed to (not exported, a grant per picture).
 */
class PictureProvider : ContentProvider() {
    override fun onCreate() = true
    private fun file(uri: Uri) = File(dir(context!!), File(uri.lastPathSegment.orEmpty()).name).takeIf { it.isFile } ?: throw FileNotFoundException(uri.toString())
    override fun getType(uri: Uri): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()) ?: "image/*"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        val f = file(uri)
        val columns = (projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray(), 1).apply { addRow(columns.map { if (it == OpenableColumns.SIZE) f.length() else f.name }) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

    companion object {
        private const val KEPT = 5
        private fun dir(ctx: Context) = File(ctx.cacheDir, "pictures").apply { mkdirs() }

        /** Keeps [bytes] for handing on; only the last few stay. */
        fun keep(ctx: Context, bytes: ByteArray, type: String?): Uri {
            val end = type?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "png"
            dir(ctx).listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEPT - 1).forEach { it.delete() }
            val f = File(dir(ctx), "image-${System.currentTimeMillis()}.$end").apply { writeBytes(bytes) }
            return Uri.Builder().scheme("content").authority(ctx.packageName + ".pictures").appendPath(f.name).build()
        }
    }
}
